package net.sabafly.mailbox.paper.service;

import net.sabafly.mailbox.paper.storage.PaperAttachmentCodec;
import net.sabafly.mailbox.common.concurrent.AsyncExecutor;
import net.sabafly.mailbox.common.service.UserLifecycleGuard;

import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.paper.utils.EconomyUtils;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.storage.StorageMapper;
import net.sabafly.mailbox.api.storage.AnnouncementStore;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.StoredTemplateAnnouncement;
import net.sabafly.mailbox.api.storage.TemplateStore;
import static net.sabafly.mailbox.common.storage.StorageFutures.await;
import net.sabafly.mailbox.common.mail.MailImpl;
import net.sabafly.mailbox.common.mail.MailTemplateImpl;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.common.mail.TemplateAnnouncementImpl;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailDraft;
import net.sabafly.mailbox.api.model.MailMetadataKeys;
import net.sabafly.mailbox.api.model.MailTemplate;
import net.sabafly.mailbox.api.model.MailTemplateDraft;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.TemplateAnnouncement;
import net.sabafly.mailbox.api.query.Page;
import net.sabafly.mailbox.api.service.MailService;
import net.sabafly.mailbox.api.service.TemplateService;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

@NullMarked
public class TemplateServiceImpl implements TemplateService {

    private static final Logger LOGGER = LoggerFactory.getLogger(TemplateServiceImpl.class);
    static final int BROADCAST_CHUNK_SIZE = 100;

    private final DataStore dataStore;
    private final StorageMapper mapper;
    private final AsyncExecutor executor;
    private final MailService mailService;
    private final Supplier<Config> configSupplier;
    private final BooleanSupplier vaultEnabledSupplier;
    private final Consumer<UUID> statsInvalidator;
    private volatile UserLifecycleGuard lifecycleGuard = new UserLifecycleGuard();

    public TemplateServiceImpl(DataStore dataStore, AsyncExecutor executor, MailService mailService) {
        this(
                dataStore,
                executor,
                mailService,
                () -> MailBoxPaper.tryConfig().orElseGet(Config::new),
                EconomyUtils::isAvailable,
                _ -> {
                });
    }

    public TemplateServiceImpl(
            DataStore dataStore,
            AsyncExecutor executor,
            MailService mailService,
            Supplier<Config> configSupplier,
            BooleanSupplier vaultEnabledSupplier,
            Consumer<UUID> statsInvalidator) {
        this(dataStore, PaperAttachmentCodec.DEFAULT_MAPPER, executor, mailService, configSupplier, vaultEnabledSupplier, statsInvalidator);
    }

    public TemplateServiceImpl(
            DataStore dataStore,
            StorageMapper mapper,
            AsyncExecutor executor,
            MailService mailService,
            Supplier<Config> configSupplier,
            BooleanSupplier vaultEnabledSupplier,
            Consumer<UUID> statsInvalidator) {
        this.dataStore = Objects.requireNonNull(dataStore, "dataStore");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.mailService = Objects.requireNonNull(mailService, "mailService");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.vaultEnabledSupplier = Objects.requireNonNull(vaultEnabledSupplier, "vaultEnabledSupplier");
        this.statsInvalidator = Objects.requireNonNull(statsInvalidator, "statsInvalidator");
    }

    public void setLifecycleGuard(UserLifecycleGuard lifecycleGuard) {
        this.lifecycleGuard = Objects.requireNonNull(lifecycleGuard, "lifecycleGuard");
    }

    private TemplateStore requireTemplateStore() {
        return dataStore.templates().orElseThrow(() -> MailException.unsupportedOperation(
                "Active DataStore '" + dataStore.id() + "' does not support templates"));
    }

    private AnnouncementStore requireAnnouncementStore() {
        return dataStore.announcements().orElseThrow(() -> MailException.unsupportedOperation(
                "Active DataStore '" + dataStore.id() + "' does not support announcements"));
    }

    @Override
    public CompletableFuture<MailTemplate> create(Consumer<MailTemplateDraft.Builder> configurator) {
        Objects.requireNonNull(configurator, "configurator");
        MailTemplateDraft.Builder builder = MailTemplateDraft.builder();
        configurator.accept(builder);
        MailTemplateDraft draft = builder.build();

        return executor.supplyAsync(() -> {
            boolean duplicate = await(requireTemplateStore().existsTemplateBySubject(draft.subject()));
            if (duplicate) {
                throw MailException.templateAlreadyExists(draft.subject());
            }
            MailUser sender = draft.sender() != null ? draft.sender() : SystemMailUser.SYSTEM_USER;
            MailTemplateImpl template = MailTemplateImpl.fromDraft(draft, sender, mapper::fromApiAttachment);
            await(requireTemplateStore().createTemplate(mapper.toStoredTemplate(template)));
            return template;
        });
    }

    @Override
    public CompletableFuture<MailTemplate> update(MailTemplate template) {
        Objects.requireNonNull(template, "template");
        Objects.requireNonNull(template.metadata(), "metadata");
        template.metadata().keys().forEach(MailMetadataKeys::requireNotReserved);
        return executor.supplyAsync(() -> {
            if (template.codPrice() > 0.0
                    && template.attachments().stream().anyMatch(a -> a.type().equals(AttachmentType.CURRENCY))) {
                throw MailException.codInvalidAmount("COD mail template cannot contain Vault currency attachments");
            }
            MailTemplateImpl impl = template instanceof MailTemplateImpl existing
                    ? new MailTemplateImpl(existing)
                    : MailTemplateImpl.fromDraft(MailTemplateDraft.builder()
                                    .subject(template.subject())
                                    .content(template.content())
                                    .sender(template.sender())
                                    .attachments(template.attachments())
                                    .autoSend(template.autoSend())
                                    .startTime(template.startTime())
                                    .endTime(template.endTime())
                                    .interval(template.interval())
                                    .permission(template.permission())
                                    .codPrice(template.codPrice())
                                    .metadata(template.metadata())
                                    .build(), template.sender(), mapper::fromApiAttachment);
            await(requireTemplateStore().updateTemplate(mapper.toStoredTemplate(impl)));
            return impl;
        });
    }

    @Override
    public CompletableFuture<Optional<MailTemplate>> findById(UUID id) {
        Objects.requireNonNull(id, "id");
        return executor.supplyAsync(() -> await(requireTemplateStore().getTemplate(id)).map(mapper::fromStoredTemplate).map(t -> (MailTemplate) t));
    }

    @Override
    public CompletableFuture<Optional<MailTemplate>> findBySubject(String subject) {
        Objects.requireNonNull(subject, "subject");
        return executor.supplyAsync(() -> await(requireTemplateStore().getTemplateBySubject(subject, false)).map(mapper::fromStoredTemplate)
                .map(t -> (MailTemplate) t));
    }

    @Override
    public CompletableFuture<Page<MailTemplate>> list(int page, int pageSize) {
        return executor.supplyAsync(() -> {
            long total = await(requireTemplateStore().countTemplates());
            List<MailTemplate> items = List.copyOf(mapper.fromStoredTemplates(await(requireTemplateStore().getTemplates(page, pageSize))));
            return new Page<>(items, page, pageSize, total);
        });
    }

    @Override
    public CompletableFuture<Page<MailTemplate>> listBySender(MailUser sender, int page, int pageSize) {
        Objects.requireNonNull(sender, "sender");
        return executor.supplyAsync(() -> {
            long total = await(requireTemplateStore().countTemplatesBySender(sender));
            List<MailTemplate> items = List.copyOf(mapper.fromStoredTemplates(await(requireTemplateStore().getTemplatesBySender(sender, page, pageSize))));
            return new Page<>(items, page, pageSize, total);
        });
    }

    @Override
    public CompletableFuture<List<MailTemplate>> listAll() {
        return executor.supplyAsync(() -> List.copyOf(mapper.fromStoredTemplates(await(requireTemplateStore().getAllTemplates()))));
    }

    @Override
    public CompletableFuture<Void> delete(UUID templateId) {
        Objects.requireNonNull(templateId, "templateId");
        return executor.runAsync(() -> {
            MailTemplateImpl template = await(requireTemplateStore().getTemplate(templateId)).map(mapper::fromStoredTemplate)
                    .orElseThrow(() -> MailException.templateNotFound(templateId.toString()));
            await(requireTemplateStore().deleteTemplate(template.id()));
        });
    }

    @Override
    public CompletableFuture<Mail> sendTemplate(UUID templateId, MailUser receiver) {
        Objects.requireNonNull(templateId, "templateId");
        Objects.requireNonNull(receiver, "receiver");
        return executor.supplyAsync(() -> await(requireTemplateStore().getTemplate(templateId)).map(mapper::fromStoredTemplate)
                .orElseThrow(() -> MailException.templateNotFound(templateId.toString())))
                .thenCompose(template -> {
                    var rendered = template.createMail(receiver);
                    if (template.codPrice() > 0.0 && rendered.attachmentsInternal().isEmpty()) {
                        return CompletableFuture.failedFuture(
                                MailException.missingRequirements("COD template requires at least one attachment"));
                    }
                    MailDraft draft = MailDraft.builder()
                            .sender(rendered.sender())
                            .receiver(receiver)
                            .subject(rendered.subject())
                            .content(rendered.content())
                            .attachments(rendered.attachmentsInternal())
                            .codPrice(template.codPrice())
                            .metadata(template.metadata())
                            .build();
                    if (mailService instanceof MailServiceImpl impl) {
                        return impl.sendFromTemplate(draft, template.id());
                    }
                    return mailService.send(draft);
                });
    }

    @Override
    public CompletableFuture<TemplateAnnouncement> announce(UUID templateId, @Nullable LocalDateTime endAt) {
        Objects.requireNonNull(templateId, "templateId");
        return executor.supplyAsync(() -> {
            MailTemplateImpl template = await(requireTemplateStore().getTemplate(templateId)).map(mapper::fromStoredTemplate)
                    .orElseThrow(() -> MailException.templateNotFound(templateId.toString()));
            LocalDateTime now = LocalDateTime.now();
            if (endAt != null && !endAt.isAfter(now)) {
                throw new IllegalArgumentException("Announcement end_at must be in the future");
            }
            if (!dataStore.capabilities().supportsGlobalUserEnumeration()) {
                throw MailException.unsupportedOperation(
                        "Active DataStore '" + dataStore.id() + "' does not support global user enumeration required for announcements");
            }
            validateAnnouncementTemplate(template);
            if (!isActiveSender(template.sender())) {
                throw MailException.userDisabled(template.sender().key().asMinimalString());
            }

            TemplateAnnouncementImpl snapshot = TemplateAnnouncementImpl.fromTemplate(template, now, endAt);
            await(requireAnnouncementStore().createAnnouncement(mapper.toStoredAnnouncement(snapshot)));

            return broadcastToRegisteredPlayers(snapshot);
        });
    }

    @Override
    public CompletableFuture<TemplateAnnouncement> resumeAnnouncement(UUID announcementId) {
        Objects.requireNonNull(announcementId, "announcementId");
        return executor.supplyAsync(() -> {
            TemplateAnnouncementImpl announcement = await(requireAnnouncementStore().getAnnouncement(announcementId)).map(mapper::fromStoredAnnouncement)
                    .orElseThrow(() -> MailException.announcementNotFound(announcementId));
            if (announcement.isCancelled()) {
                throw new IllegalStateException("Cannot resume a cancelled announcement: " + announcementId);
            }
            if (!isAnnouncementDeliverable(announcement)) {
                throw MailException.codDisabled("Announcement cannot be delivered under current COD/Vault settings");
            }
            return broadcastToRegisteredPlayers(announcement);
        });
    }

    private TemplateAnnouncement broadcastToRegisteredPlayers(TemplateAnnouncementImpl announcement) {
        if (!dataStore.capabilities().supportsGlobalUserEnumeration()) {
            throw MailException.unsupportedOperation(
                    "Active DataStore '" + dataStore.id() + "' does not support global user enumeration required for announcements");
        }
        if (!isActiveSender(announcement.sender())) {
            throw MailException.userDisabled(announcement.sender().key().asMinimalString());
        }
        AnnouncementStore annStore = requireAnnouncementStore();
        StoredTemplateAnnouncement storedAnnouncement = mapper.toStoredAnnouncement(announcement);
        long newlyDelivered = 0L;
        UserLifecycleGuard guard = this.lifecycleGuard;
        UUID senderId = announcement.sender().id();
        @Nullable UUID afterUserId = null;

        while (true) {
            List<PlayerUser> chunk = await(dataStore.users()
                    .getUndeliveredActivePlayerUsers(announcement.id(), afterUserId, BROADCAST_CHUNK_SIZE));
            if (chunk.isEmpty()) {
                break;
            }
            afterUserId = chunk.getLast().id();

            List<UUID> acquiredReceivers = new ArrayList<>(chunk.size());
            List<AnnouncementStore.DeliveryEntry> deliveries = new ArrayList<>(chunk.size());
            try {
                for (PlayerUser player : chunk) {
                    UUID receiverId = player.id();
                    try {
                        guard.acquireSend(senderId, receiverId);
                    } catch (MailException e) {
                        LOGGER.warn("Skipping announcement {} delivery for player {} ({}): {}",
                                announcement.id(), player.name(), receiverId, e.getMessage());
                        continue;
                    }
                    acquiredReceivers.add(receiverId);
                    try {
                        MailImpl mail = announcement.createMail(player);
                        deliveries.add(new AnnouncementStore.DeliveryEntry(player, mapper.toStoredMail(mail)));
                    } catch (RuntimeException e) {
                        LOGGER.warn("Failed to build announcement {} mail for player {} ({}); continuing with remaining recipients",
                                announcement.id(), player.name(), receiverId, e);
                    }
                }

                if (!deliveries.isEmpty()) {
                    AnnouncementStore.BatchDeliveryResult result = await(
                            annStore.tryDeliverAnnouncementMailBatch(storedAnnouncement, deliveries));
                    for (UUID deliveredUserId : result.deliveredUserIds()) {
                        newlyDelivered++;
                        statsInvalidator.accept(deliveredUserId);
                    }
                    if (!result.announcementActive()) {
                        break;
                    }
                }
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to deliver announcement {} batch of {} recipients; continuing with remaining chunks",
                        announcement.id(), deliveries.size(), e);
            } finally {
                for (UUID receiverId : acquiredReceivers) {
                    guard.releaseSend(senderId, receiverId);
                }
            }

            if (chunk.size() < BROADCAST_CHUNK_SIZE) {
                break;
            }
        }

        long fallbackCount = announcement.deliveredCount() + newlyDelivered;
        try {
            return await(annStore.getAnnouncement(announcement.id())).map(mapper::fromStoredAnnouncement)
                    .<TemplateAnnouncement>map(a -> a)
                    .orElseGet(() -> announcement.withDeliveredCount(fallbackCount));
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to reload announcement {} after broadcast; returning best-effort count {}",
                    announcement.id(), fallbackCount, e);
            return announcement.withDeliveredCount(fallbackCount);
        }
    }

    @Override
    public CompletableFuture<Optional<TemplateAnnouncement>> findAnnouncement(UUID announcementId) {
        Objects.requireNonNull(announcementId, "announcementId");
        return executor.supplyAsync(() -> await(requireAnnouncementStore().getAnnouncement(announcementId)).map(mapper::fromStoredAnnouncement).map(a -> a));
    }

    @Override
    public CompletableFuture<Page<TemplateAnnouncement>> listAnnouncements(int page, int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.max(1, pageSize);
        return executor.supplyAsync(() -> {
            long total = await(requireAnnouncementStore().countAnnouncements());
            List<TemplateAnnouncement> items = List.copyOf(mapper.fromStoredAnnouncements(await(requireAnnouncementStore().getAnnouncements(safePage, safeSize))));
            return new Page<>(items, safePage, safeSize, total);
        });
    }

    @Override
    public CompletableFuture<Page<TemplateAnnouncement>> listAnnouncementsByTemplate(
            UUID templateId, int page, int pageSize) {
        Objects.requireNonNull(templateId, "templateId");
        int safePage = Math.max(1, page);
        int safeSize = Math.max(1, pageSize);
        return executor.supplyAsync(() -> {
            long total = await(requireAnnouncementStore().countAnnouncementsByTemplate(templateId));
            List<TemplateAnnouncement> items = List
                    .copyOf(mapper.fromStoredAnnouncements(await(requireAnnouncementStore().getAnnouncementsByTemplate(templateId, safePage, safeSize))));
            return new Page<>(items, safePage, safeSize, total);
        });
    }

    @Override
    public CompletableFuture<Boolean> cancelAnnouncement(UUID announcementId) {
        Objects.requireNonNull(announcementId, "announcementId");
        return executor.supplyAsync(() -> await(requireAnnouncementStore().cancelAnnouncement(announcementId, LocalDateTime.now())));
    }

    public CompletableFuture<Long> countActiveAnnouncementsByTemplate(UUID templateId) {
        Objects.requireNonNull(templateId, "templateId");
        return executor
                .supplyAsync(() -> await(requireAnnouncementStore().countActiveAnnouncementsByTemplate(templateId, LocalDateTime.now())));
    }

    public CompletableFuture<Integer> countRegisteredPlayers() {
        if (!dataStore.capabilities().supportsGlobalUserEnumeration()) {
            return CompletableFuture.failedFuture(MailException.unsupportedOperation(
                    "Active DataStore '" + dataStore.id() + "' does not support global user enumeration"));
        }
        return executor.supplyAsync(() -> await(dataStore.users().countActivePlayerUsers()));
    }

    /**
     * Delivers any currently active announcements not yet received by the given
     * player. Intended to be invoked on player login after ensuring the user
     * exists in the database.
     */
    public int deliverActiveAnnouncements(PlayerUser user) {
        Objects.requireNonNull(user, "user");
        if (!user.isActive()) {
            return 0;
        }
        LocalDateTime now = LocalDateTime.now();
        Optional<AnnouncementStore> annStoreOpt = dataStore.announcements();
        if (annStoreOpt.isEmpty()) {
            return 0;
        }
        AnnouncementStore annStore = annStoreOpt.get();
        List<TemplateAnnouncementImpl> active = mapper.fromStoredAnnouncements(await(annStore.getActiveAnnouncements(now)));
        if (active.isEmpty()) {
            return 0;
        }
        List<UUID> activeIds = active.stream().map(TemplateAnnouncementImpl::id).toList();
        Set<UUID> alreadyDelivered = await(annStore.getDeliveredAnnouncementIds(user.id(), activeIds));
        int delivered = 0;
        try {
            for (TemplateAnnouncementImpl announcement : active) {
                if (alreadyDelivered.contains(announcement.id())) {
                    continue;
                }
                if (!isAnnouncementDeliverable(announcement) || !isActiveSender(announcement.sender())) {
                    continue;
                }
                UserLifecycleGuard guard = this.lifecycleGuard;
                UUID senderId = announcement.sender().id();
                UUID receiverId = user.id();
                try {
                    guard.acquireSend(senderId, receiverId);
                } catch (MailException e) {
                    continue;
                }
                try {
                    MailImpl mail = announcement.createMail(user);
                    if (await(annStore.tryDeliverAnnouncementMail(user, mapper.toStoredAnnouncement(announcement), mapper.toStoredMail(mail)))) {
                        delivered++;
                    }
                } finally {
                    guard.releaseSend(senderId, receiverId);
                }
            }
        } finally {
            if (delivered > 0) {
                statsInvalidator.accept(user.id());
            }
        }
        return delivered;
    }

    private void validateAnnouncementTemplate(MailTemplateImpl template) {
        if (template.codPrice() <= 0.0) {
            return;
        }
        Config cfg = configSupplier.get();
        if (!cfg.cod.enabled || !vaultEnabledSupplier.getAsBoolean()) {
            throw MailException.codDisabled("COD announcements require COD and Vault to be enabled");
        }
        if (template.attachmentsInternal().isEmpty()) {
            throw MailException.missingRequirements("COD template requires at least one attachment");
        }
        if (template.attachmentsInternal().stream().anyMatch(a -> a.getType().equals(AttachmentType.CURRENCY))) {
            throw MailException.codInvalidAmount("COD mail template cannot contain Vault currency attachments");
        }
    }

    private boolean isAnnouncementDeliverable(TemplateAnnouncementImpl announcement) {
        if (announcement.codPrice() <= 0.0) {
            return true;
        }
        Config cfg = configSupplier.get();
        return cfg.cod.enabled
                && vaultEnabledSupplier.getAsBoolean()
                && !announcement.attachmentsInternal().isEmpty()
                && announcement.attachmentsInternal().stream().noneMatch(a -> a.getType().equals(AttachmentType.CURRENCY));
    }

    private boolean isActiveSender(MailUser sender) {
        if (sender instanceof SystemUser || SystemMailUser.SYSTEM_UUID.equals(sender.id())) {
            return true;
        }
        return await(dataStore.users().getUser(sender.id()))
                .map(MailUser::isActive)
                .orElse(false);
    }
}
