package net.sabafly.mailbox.common.schedule;

import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.api.storage.AutoSendTemplateHeader;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.DataStoreCapabilities;
import net.sabafly.mailbox.api.storage.LoginNotificationSummary;
import net.sabafly.mailbox.api.storage.NotificationEvent;
import net.sabafly.mailbox.api.storage.NotificationEventType;
import net.sabafly.mailbox.api.storage.NotificationSubscription;
import net.sabafly.mailbox.api.storage.StoredMailTemplate;
import net.sabafly.mailbox.api.storage.TemplateStore;
import net.sabafly.mailbox.api.storage.UserStore;
import net.sabafly.mailbox.api.storage.UserTemplateKey;
import net.sabafly.mailbox.common.MailBox;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.mail.MailImpl;
import net.sabafly.mailbox.common.mail.MailTemplateImpl;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.common.notification.NotificationService;
import net.sabafly.mailbox.common.service.UserLifecycleGuard;
import net.sabafly.mailbox.common.storage.StorageMapper;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

@NullMarked
public class ScheduleManager {

    private final DataStore dataStore;
    private final StorageMapper mapper;
    private final Runnable expiredCodProcessor;
    private final NotificationService notificationService;
    private final Consumer<UUID> statsInvalidator;
    private final PlatformScheduler scheduler;
    private final Predicate<UUID> onlinePlayerCheck;
    private final Supplier<Collection<UUID>> onlinePlayersSupplier;
    private final BiFunction<UUID, String, TriState> permissionChecker;
    private final Supplier<Config> configSupplier;
    private final BooleanSupplier economyAvailableSupplier;
    private final Supplier<LocalDateTime> clock;
    private volatile UserLifecycleGuard lifecycleGuard = new UserLifecycleGuard();
    private volatile @Nullable ScheduledHandle task;
    private volatile @Nullable ScheduledHandle codExpireTask;
    private volatile @Nullable NotificationSubscription pushSubscription;
    private volatile boolean running;
    private final AtomicBoolean processingSchedule = new AtomicBoolean(false);
    private final AtomicBoolean processingExpiredCod = new AtomicBoolean(false);

    private record DueHeader(AutoSendTemplateHeader header, long intervalCount) {
    }

    private record DueTemplate(MailTemplateImpl template, long intervalCount) {
    }

    public ScheduleManager(
            DataStore dataStore,
            StorageMapper mapper,
            Runnable expiredCodProcessor,
            NotificationService notificationService,
            Consumer<UUID> statsInvalidator,
            PlatformScheduler scheduler,
            Predicate<UUID> onlinePlayerCheck,
            Supplier<Collection<UUID>> onlinePlayersSupplier,
            BiFunction<UUID, String, TriState> permissionChecker) {
        this(
                dataStore,
                mapper,
                expiredCodProcessor,
                notificationService,
                statsInvalidator,
                scheduler,
                onlinePlayerCheck,
                onlinePlayersSupplier,
                permissionChecker,
                MailBox::config,
                () -> MailBox.tryExtensions().map(ModuleExtensions::hasAvailableEconomy).orElse(false),
                LocalDateTime::now);
    }

    public ScheduleManager(
            DataStore dataStore,
            StorageMapper mapper,
            Runnable expiredCodProcessor,
            NotificationService notificationService,
            Consumer<UUID> statsInvalidator,
            PlatformScheduler scheduler,
            Predicate<UUID> onlinePlayerCheck,
            Supplier<Collection<UUID>> onlinePlayersSupplier,
            BiFunction<UUID, String, TriState> permissionChecker,
            Supplier<Config> configSupplier,
            BooleanSupplier economyAvailableSupplier,
            Supplier<LocalDateTime> clock) {
        this.dataStore = Objects.requireNonNull(dataStore, "dataStore");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.expiredCodProcessor = Objects.requireNonNull(expiredCodProcessor, "expiredCodProcessor");
        this.notificationService = Objects.requireNonNull(notificationService, "notificationService");
        this.statsInvalidator = Objects.requireNonNull(statsInvalidator, "statsInvalidator");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.onlinePlayerCheck = Objects.requireNonNull(onlinePlayerCheck, "onlinePlayerCheck");
        this.onlinePlayersSupplier = Objects.requireNonNull(onlinePlayersSupplier, "onlinePlayersSupplier");
        this.permissionChecker = Objects.requireNonNull(permissionChecker, "permissionChecker");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.economyAvailableSupplier = Objects.requireNonNull(economyAvailableSupplier, "economyAvailableSupplier");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public void setLifecycleGuard(UserLifecycleGuard lifecycleGuard) {
        this.lifecycleGuard = Objects.requireNonNull(lifecycleGuard, "lifecycleGuard");
    }

    public boolean isPeriodicSchedulingActive() {
        return task != null || codExpireTask != null;
    }

    public boolean isPeriodicTickActive() {
        return task != null;
    }

    public boolean isCodSchedulingActive() {
        return codExpireTask != null;
    }

    public boolean isPushSubscriptionActive() {
        NotificationSubscription sub = pushSubscription;
        return sub != null && sub.isActive();
    }

    public synchronized void start() {
        stop();
        running = true;
        DataStoreCapabilities capabilities = dataStore.capabilities();
        boolean runLocalScheduling = capabilities.runsLocalScheduling();
        boolean supportsPush = capabilities.supportsPushNotifications();

        if (supportsPush) {
            try {
                NotificationSubscription subscription = dataStore.notifications()
                        .subscribeNotifications(this::handlePushNotification);
                if (subscription != null && subscription.isActive()) {
                    pushSubscription = subscription;
                } else {
                    if (subscription != null) {
                        subscription.unsubscribe();
                    }
                    MailBox.logger().warn(
                            "DataStore '{}' declares supportsPushNotifications=true but returned an inactive subscription.",
                            dataStore.id());
                }
            } catch (Exception e) {
                MailBox.logger().error(
                        "Failed to subscribe to push notifications from DataStore '{}'",
                        dataStore.id(), e);
            }
        }

        boolean pollNotifications = pushSubscription == null;
        boolean runAutoSend = runLocalScheduling && dataStore.templates().isPresent();

        if (!scheduler.supportsScheduledTasks()) {
            if (pollNotifications || runAutoSend || runLocalScheduling) {
                MailBox.logger().warn(
                        "PlatformScheduler does not support scheduled tasks; skipping periodic notification polling, auto-send, and COD expiration tasks.");
            }
            return;
        }

        if (pollNotifications || runAutoSend) {
            task = scheduler.scheduleAtFixedRate(() -> {
                if (!processingSchedule.compareAndSet(false, true)) {
                    return;
                }
                try {
                    runPeriodicTick(pollNotifications, runAutoSend);
                } catch (Exception e) {
                    MailBox.logger().error("Failed to run periodic mail schedule", e);
                } finally {
                    processingSchedule.set(false);
                }
            }, 0, 1, TimeUnit.SECONDS);
        }

        if (runLocalScheduling) {
            codExpireTask = scheduler.scheduleAtFixedRate(() -> {
                if (!processingExpiredCod.compareAndSet(false, true)) {
                    return;
                }
                try {
                    expiredCodProcessor.run();
                } catch (Exception e) {
                    MailBox.logger().error("Failed to process expired COD mails", e);
                } finally {
                    processingExpiredCod.set(false);
                }
            }, 5, 10, TimeUnit.SECONDS);
        } else {
            MailBox.logger().info(
                    "DataStore '{}' delegates scheduling (runsLocalScheduling=false); suppressing local auto-send and COD expiration tasks.",
                    dataStore.id());
        }
    }

    /**
     * Handles a real-time push notification event from a pub/sub-capable {@link DataStore}.
     * Safe to invoke from any broker or I/O thread.
     */
    void handlePushNotification(@Nullable NotificationEvent event) {
        if (!running || event == null) {
            return;
        }
        UUID recipientId = event.recipientId();
        try {
            statsInvalidator.accept(recipientId);
        } catch (Exception e) {
            MailBox.logger().error("Failed to invalidate mail stats for {} on push notification", recipientId, e);
        }

        if (event.type() == NotificationEventType.NEW_MAIL && event.newMailCount() > 0) {
            if (!onlinePlayerCheck.test(recipientId)) {
                return;
            }
            UserStore userStore = dataStore.users();
            if (userStore == null) {
                dispatchPushNotification(recipientId, event.newMailCount());
                return;
            }
            try {
                userStore.getUser(recipientId).whenComplete((userOpt, err) -> {
                    if (err != null) {
                        MailBox.logger().error("Failed to verify active user {} for push notification", recipientId, err);
                        return;
                    }
                    if (!running || userOpt == null || userOpt.isEmpty() || !userOpt.get().isActive()) {
                        return;
                    }
                    if (onlinePlayerCheck.test(recipientId)) {
                        dispatchPushNotification(recipientId, event.newMailCount());
                    }
                });
            } catch (Exception e) {
                MailBox.logger().error("Failed to verify active user {} for push notification", recipientId, e);
            }
        }
    }

    private void dispatchPushNotification(UUID recipientId, int count) {
        try {
            notificationService.notifyNewMail(recipientId, count);
        } catch (Exception e) {
            MailBox.logger().error("Failed to dispatch push mail notification for {}", recipientId, e);
        }
    }

    void runPeriodicTick(boolean pollNotifications, boolean runAutoSend) {
        List<UUID> onlineIds = List.copyOf(onlinePlayersSupplier.get());
        if (onlineIds.isEmpty()) {
            return;
        }

        Set<UUID> activeOnlineIdSet = dataStore.users().getActivePlayerUserIds(onlineIds).join();
        if (activeOnlineIdSet.isEmpty()) {
            return;
        }
        List<UUID> activeOnlineIds = new ArrayList<>(activeOnlineIdSet.size());
        for (UUID id : onlineIds) {
            if (activeOnlineIdSet.contains(id)) {
                activeOnlineIds.add(id);
            }
        }
        if (activeOnlineIds.isEmpty()) {
            return;
        }

        if (pollNotifications) {
            Map<UUID, Integer> unreadNotificationCounts = dataStore.notifications()
                    .consumeUnreadNotificationCounts(activeOnlineIds)
                    .join();
            for (Map.Entry<UUID, Integer> entry : unreadNotificationCounts.entrySet()) {
                int count = entry.getValue();
                if (count <= 0) {
                    continue;
                }
                notificationService.notifyNewMail(entry.getKey(), count);
            }
        }

        if (!runAutoSend) {
            return;
        }

        Optional<TemplateStore> templateStoreOpt = dataStore.templates();
        if (templateStoreOpt.isEmpty()) {
            return;
        }
        TemplateStore templateStore = templateStoreOpt.get();

        LocalDateTime now = clock.get();
        List<AutoSendTemplateHeader> headers = templateStore
                .getActiveAutoSendTemplateHeaders(now)
                .join()
                .stream()
                .filter(this::isValidAutoSendTemplateHeader)
                .toList();
        if (headers.isEmpty()) {
            return;
        }

        List<UUID> templateIds = headers.stream().map(AutoSendTemplateHeader::id).toList();
        Map<UserTemplateKey, LocalDateTime> deliveredTimes = templateStore
                .getUserTemplateTimesBatch(activeOnlineIds, templateIds)
                .join();

        Map<UUID, List<DueHeader>> dueByPlayer = new LinkedHashMap<>();
        Set<UUID> dueTemplateIds = new LinkedHashSet<>();
        for (UUID playerId : activeOnlineIds) {
            List<DueHeader> dueHeaders = new ArrayList<>();
            for (AutoSendTemplateHeader header : headers) {
                long intervalCount = header.intervalCount(now);
                UserTemplateKey key = new UserTemplateKey(
                        playerId, header.id(), (int) intervalCount);
                LocalDateTime deliveredAt = deliveredTimes.get(key);
                if (deliveredAt != null) {
                    Duration interval = header.interval();
                    if (interval == null || Duration.between(deliveredAt, now).compareTo(interval) < 0) {
                        continue;
                    }
                }
                dueHeaders.add(new DueHeader(header, intervalCount));
                dueTemplateIds.add(header.id());
            }
            if (!dueHeaders.isEmpty()) {
                dueByPlayer.put(playerId, dueHeaders);
            }
        }
        if (dueByPlayer.isEmpty()) {
            return;
        }

        Map<UUID, MailUser> hydratedUsers = dataStore.users().getUsersByIds(dueByPlayer.keySet()).join();
        Map<UUID, StoredMailTemplate> hydratedStoredTemplates = templateStore.getTemplatesByIds(dueTemplateIds).join();
        Map<UUID, MailTemplateImpl> hydratedTemplates = new HashMap<>(hydratedStoredTemplates.size());
        for (Map.Entry<UUID, StoredMailTemplate> entry : hydratedStoredTemplates.entrySet()) {
            MailTemplateImpl template = mapper.fromStoredTemplate(entry.getValue());
            if (template.autoSend() && isValidAutoSendTemplate(template)) {
                hydratedTemplates.put(entry.getKey(), template);
            }
        }
        if (hydratedTemplates.isEmpty()) {
            return;
        }

        for (Map.Entry<UUID, List<DueHeader>> entry : dueByPlayer.entrySet()) {
            UUID playerId = entry.getKey();
            if (!(hydratedUsers.get(playerId) instanceof PlayerUser playerMailUser)
                    || !playerMailUser.isActive()) {
                continue;
            }
            List<DueTemplate> dueTemplates = new ArrayList<>();
            for (DueHeader dueHeader : entry.getValue()) {
                MailTemplateImpl template = hydratedTemplates.get(dueHeader.header().id());
                if (template != null && Objects.equals(template.interval(), dueHeader.header().interval())) {
                    dueTemplates.add(new DueTemplate(template, dueHeader.intervalCount()));
                }
            }
            if (dueTemplates.isEmpty()) {
                continue;
            }

            scheduler.runForPlayerSync(playerId, () -> {
                List<DueTemplate> permitted = new ArrayList<>();
                for (DueTemplate due : dueTemplates) {
                    String permission = due.template().permission();
                    if (permission == null || permissionChecker.apply(playerId, permission) == TriState.TRUE) {
                        permitted.add(due);
                    }
                }
                if (permitted.isEmpty()) {
                    return;
                }
                scheduler.runAsyncNow(() -> {
                    UserLifecycleGuard guard = this.lifecycleGuard;
                    UUID receiverId = playerMailUser.id();
                    for (DueTemplate due : permitted) {
                        UUID senderId = due.template().sender().id();
                        try {
                            guard.acquireSend(senderId, receiverId);
                        } catch (MailException e) {
                            continue;
                        }
                        try {
                            MailImpl mail = due.template().createAutoSendMail(playerMailUser, due.intervalCount());
                            if (templateStore.tryDeliverAutoSendMail(
                                    playerMailUser,
                                    due.template().id(),
                                    (int) due.intervalCount(),
                                    due.template().interval(),
                                    mapper.toStoredMail(mail)).join()) {
                                statsInvalidator.accept(playerMailUser.id());
                            }
                        } finally {
                            guard.releaseSend(senderId, receiverId);
                        }
                    }
                });
            });
        }
    }

    private boolean isValidAutoSendTemplateHeader(AutoSendTemplateHeader header) {
        if (!SystemMailUser.SYSTEM_UUID.equals(header.senderId()) && !header.senderActive()) {
            return false;
        }
        if (header.codPrice() <= 0.0) {
            return true;
        }
        return header.hasAttachments()
                && !header.hasCurrencyAttachment()
                && configSupplier.get().cod.enabled
                && economyAvailableSupplier.getAsBoolean();
    }

    private boolean isValidAutoSendTemplate(MailTemplateImpl template) {
        MailUser sender = template.sender();
        if (!(sender instanceof SystemUser)
                && !SystemMailUser.SYSTEM_UUID.equals(sender.id())
                && !sender.isActive()) {
            return false;
        }
        if (template.codPrice() <= 0.0) {
            return true;
        }
        return !template.attachmentsInternal().isEmpty()
                && template.attachmentsInternal().stream().noneMatch(a -> a.getType().equals(AttachmentType.CURRENCY))
                && configSupplier.get().cod.enabled
                && economyAvailableSupplier.getAsBoolean();
    }

    public void checkNotify(UUID playerId, PlayerUser user, boolean login) {
        LoginNotificationSummary summary = login
                ? dataStore.mails().getLoginNotificationSummary(user).join()
                : LoginNotificationSummary.EMPTY;
        int unreadNotifications = Optional.ofNullable(
                        dataStore.notifications().consumeUnreadNotificationCounts(List.of(user.id())).join()
                                .get(user.id()))
                .orElse(0);
        notificationService.notifyLogin(playerId, summary, unreadNotifications);
    }

    public synchronized void stop() {
        running = false;
        NotificationSubscription sub = pushSubscription;
        if (sub != null) {
            pushSubscription = null;
            try {
                sub.unsubscribe();
            } catch (Exception e) {
                MailBox.logger().error("Failed to unsubscribe from DataStore '{}' push notifications", dataStore.id(), e);
            }
        }
        ScheduledHandle currentTask = task;
        if (currentTask != null) {
            task = null;
            currentTask.cancel();
        }
        ScheduledHandle currentCodTask = codExpireTask;
        if (currentCodTask != null) {
            codExpireTask = null;
            currentCodTask.cancel();
        }
    }
}
