package net.sabafly.mailBox.service;

import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.utils.EconomyUtils;
import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.database.Database;
import net.sabafly.mailBox.mail.MailImpl;
import net.sabafly.mailBox.mail.MailTemplateImpl;
import net.sabafly.mailBox.mail.PlayerMailUser;
import net.sabafly.mailBox.mail.SystemMailUser;
import net.sabafly.mailBox.mail.TemplateAnnouncementImpl;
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

    private final Database database;
    private final AsyncExecutor executor;
    private final MailService mailService;
    private final Supplier<Config> configSupplier;
    private final BooleanSupplier vaultEnabledSupplier;
    private final Consumer<UUID> statsInvalidator;

    public TemplateServiceImpl(Database database, AsyncExecutor executor, MailService mailService) {
        this(
                database,
                executor,
                mailService,
                () -> MailBox.tryConfig().orElseGet(Config::new),
                EconomyUtils::isAvailable,
                _ -> {
                });
    }

    public TemplateServiceImpl(
            Database database,
            AsyncExecutor executor,
            MailService mailService,
            Supplier<Config> configSupplier,
            BooleanSupplier vaultEnabledSupplier,
            Consumer<UUID> statsInvalidator) {
        this.database = Objects.requireNonNull(database, "database");
        this.executor = Objects.requireNonNull(executor, "executor");
        this.mailService = Objects.requireNonNull(mailService, "mailService");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.vaultEnabledSupplier = Objects.requireNonNull(vaultEnabledSupplier, "vaultEnabledSupplier");
        this.statsInvalidator = Objects.requireNonNull(statsInvalidator, "statsInvalidator");
    }

    @Override
    public CompletableFuture<MailTemplate> create(Consumer<MailTemplateDraft.Builder> configurator) {
        Objects.requireNonNull(configurator, "configurator");
        MailTemplateDraft.Builder builder = MailTemplateDraft.builder();
        configurator.accept(builder);
        MailTemplateDraft draft = builder.build();

        return executor.supplyAsync(() -> {
            boolean duplicate = database.existsMailTemplateBySubject(draft.subject());
            if (duplicate) {
                throw MailException.templateAlreadyExists(draft.subject());
            }
            MailUser sender = draft.sender() != null ? draft.sender() : SystemMailUser.SYSTEM_USER;
            MailTemplateImpl template = MailTemplateImpl.fromDraft(draft, sender);
            database.createMailTemplate(template);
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
                    : MailTemplateImpl.fromDraft(
                            MailTemplateDraft.builder()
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
                                    .build(),
                            template.sender());
            database.updateMailTemplate(impl);
            return impl;
        });
    }

    @Override
    public CompletableFuture<Optional<MailTemplate>> findById(UUID id) {
        Objects.requireNonNull(id, "id");
        return executor.supplyAsync(() -> database.getMailTemplate(id).map(t -> t));
    }

    @Override
    public CompletableFuture<Optional<MailTemplate>> findBySubject(String subject) {
        Objects.requireNonNull(subject, "subject");
        return executor.supplyAsync(() -> database.getMailTemplateBySubject(subject, false)
                .map(t -> (MailTemplate) t));
    }

    @Override
    public CompletableFuture<Page<MailTemplate>> list(int page, int pageSize) {
        return executor.supplyAsync(() -> {
            long total = database.countMailTemplates();
            List<MailTemplate> items = List.copyOf(database.getMailTemplates(page, pageSize));
            return new Page<>(items, page, pageSize, total);
        });
    }

    @Override
    public CompletableFuture<Page<MailTemplate>> listBySender(MailUser sender, int page, int pageSize) {
        Objects.requireNonNull(sender, "sender");
        return executor.supplyAsync(() -> {
            long total = database.countMailTemplatesBySender(sender);
            List<MailTemplate> items = List.copyOf(database.getMailTemplatesBySender(sender, page, pageSize));
            return new Page<>(items, page, pageSize, total);
        });
    }

    @Override
    public CompletableFuture<List<MailTemplate>> listAll() {
        return executor.supplyAsync(() -> List.copyOf(database.getAllMailTemplates()));
    }

    @Override
    public CompletableFuture<Void> delete(UUID templateId) {
        Objects.requireNonNull(templateId, "templateId");
        return executor.runAsync(() -> {
            MailTemplateImpl template = database.getMailTemplate(templateId)
                    .orElseThrow(() -> MailException.templateNotFound(templateId.toString()));
            database.deleteMailTemplate(template);
        });
    }

    @Override
    public CompletableFuture<Mail> sendTemplate(UUID templateId, MailUser receiver) {
        Objects.requireNonNull(templateId, "templateId");
        Objects.requireNonNull(receiver, "receiver");
        return executor.supplyAsync(() -> database.getMailTemplate(templateId)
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
            MailTemplateImpl template = database.getMailTemplate(templateId)
                    .orElseThrow(() -> MailException.templateNotFound(templateId.toString()));
            LocalDateTime now = LocalDateTime.now();
            if (endAt != null && !endAt.isAfter(now)) {
                throw new IllegalArgumentException("Announcement end_at must be in the future");
            }
            validateAnnouncementTemplate(template);

            TemplateAnnouncementImpl snapshot = TemplateAnnouncementImpl.fromTemplate(template, now, endAt);
            database.createTemplateAnnouncement(snapshot);

            return broadcastToRegisteredPlayers(snapshot);
        });
    }

    @Override
    public CompletableFuture<TemplateAnnouncement> resumeAnnouncement(UUID announcementId) {
        Objects.requireNonNull(announcementId, "announcementId");
        return executor.supplyAsync(() -> {
            TemplateAnnouncementImpl announcement = database.getTemplateAnnouncement(announcementId)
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
        List<PlayerMailUser> players = database.getAllPlayerUsers();
        long newlyDelivered = 0L;
        for (PlayerMailUser player : players) {
            try {
                MailImpl mail = announcement.createMail(player);
                if (database.tryDeliverAnnouncementMail(player, announcement, mail)) {
                    newlyDelivered++;
                    statsInvalidator.accept(player.id());
                }
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to deliver announcement {} to player {} ({}); continuing with remaining recipients",
                        announcement.id(), player.name(), player.id(), e);
            }
        }
        long fallbackCount = announcement.deliveredCount() + newlyDelivered;
        try {
            return database.getTemplateAnnouncement(announcement.id())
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
        return executor.supplyAsync(() -> database.getTemplateAnnouncement(announcementId).map(a -> a));
    }

    @Override
    public CompletableFuture<Page<TemplateAnnouncement>> listAnnouncements(int page, int pageSize) {
        int safePage = Math.max(1, page);
        int safeSize = Math.max(1, pageSize);
        return executor.supplyAsync(() -> {
            long total = database.countTemplateAnnouncements();
            List<TemplateAnnouncement> items = List.copyOf(database.getTemplateAnnouncements(safePage, safeSize));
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
            long total = database.countTemplateAnnouncementsByTemplate(templateId);
            List<TemplateAnnouncement> items = List
                    .copyOf(database.getTemplateAnnouncementsByTemplate(templateId, safePage, safeSize));
            return new Page<>(items, safePage, safeSize, total);
        });
    }

    @Override
    public CompletableFuture<Boolean> cancelAnnouncement(UUID announcementId) {
        Objects.requireNonNull(announcementId, "announcementId");
        return executor.supplyAsync(() -> database.cancelTemplateAnnouncement(announcementId, LocalDateTime.now()));
    }

    public CompletableFuture<Long> countActiveAnnouncementsByTemplate(UUID templateId) {
        Objects.requireNonNull(templateId, "templateId");
        return executor
                .supplyAsync(() -> database.countActiveTemplateAnnouncementsByTemplate(templateId, LocalDateTime.now()));
    }

    public CompletableFuture<Integer> countRegisteredPlayers() {
        return executor.supplyAsync(() -> database.getAllPlayerUsers().size());
    }

    /**
     * Delivers any currently active announcements not yet received by the given
     * player. Intended to be invoked on player login after ensuring the user
     * exists in the database.
     */
    public int deliverActiveAnnouncements(PlayerMailUser user) {
        Objects.requireNonNull(user, "user");
        LocalDateTime now = LocalDateTime.now();
        List<TemplateAnnouncementImpl> active = database.getActiveTemplateAnnouncements(now);
        if (active.isEmpty()) {
            return 0;
        }
        List<UUID> activeIds = active.stream().map(TemplateAnnouncementImpl::id).toList();
        Set<UUID> alreadyDelivered = database.getDeliveredAnnouncementIds(user.id(), activeIds);
        int delivered = 0;
        try {
            for (TemplateAnnouncementImpl announcement : active) {
                if (alreadyDelivered.contains(announcement.id())) {
                    continue;
                }
                if (!isAnnouncementDeliverable(announcement)) {
                    continue;
                }
                MailImpl mail = announcement.createMail(user);
                if (database.tryDeliverAnnouncementMail(user, announcement, mail)) {
                    delivered++;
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
}
