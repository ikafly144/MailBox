package net.sabafly.mailBox.schedule;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.mail.MailImpl;
import net.sabafly.mailBox.mail.MailTemplateImpl;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailBox.notification.NotificationService;
import net.sabafly.mailBox.service.MailServiceImpl;
import net.sabafly.mailBox.service.UserLifecycleGuard;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailBox.storage.StorageMapper;
import net.sabafly.mailBox.utils.EconomyUtils;
import net.sabafly.mailBox.utils.ThreadUtils;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailBox.mail.SystemMailUser;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.DataStoreCapabilities;
import net.sabafly.mailbox.api.storage.LoginNotificationSummary;
import net.sabafly.mailbox.api.storage.NotificationEvent;
import net.sabafly.mailbox.api.storage.NotificationEventType;
import net.sabafly.mailbox.api.storage.NotificationSubscription;
import net.sabafly.mailbox.api.storage.TemplateStore;
import net.sabafly.mailbox.api.storage.UserStore;
import net.sabafly.mailbox.api.storage.UserTemplateKey;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;

@NullMarked
public class ScheduleManager {

    @FunctionalInterface
    interface AsyncTaskScheduler {
        ScheduledTask scheduleAtFixedRate(Runnable task, long initialDelay, long period, TimeUnit unit);
    }

    private final MailBox plugin;
    private final DataStore dataStore;
    private final StorageMapper mapper;
    private final MailServiceImpl mailService;
    private final NotificationService notificationService;
    private final Consumer<UUID> statsInvalidator;
    private final AsyncTaskScheduler asyncTaskScheduler;
    private final Function<UUID, @Nullable Player> onlinePlayerLookup;
    private volatile UserLifecycleGuard lifecycleGuard = new UserLifecycleGuard();
    private volatile @Nullable ScheduledTask task;
    private volatile @Nullable ScheduledTask codExpireTask;
    private volatile @Nullable NotificationSubscription pushSubscription;
    private volatile boolean running;
    private final AtomicBoolean processingSchedule = new AtomicBoolean(false);
    private final AtomicBoolean processingExpiredCod = new AtomicBoolean(false);

    private record DueTemplate(MailTemplateImpl template, long intervalCount) {
    }

    public ScheduleManager(
            MailBox plugin,
            DataStore dataStore,
            MailServiceImpl mailService,
            NotificationService notificationService,
            Consumer<UUID> statsInvalidator) {
        this(plugin, dataStore, StorageMapper.DEFAULT, mailService, notificationService, statsInvalidator);
    }

    public ScheduleManager(
            MailBox plugin,
            DataStore dataStore,
            StorageMapper mapper,
            MailServiceImpl mailService,
            NotificationService notificationService,
            Consumer<UUID> statsInvalidator) {
        this(
                plugin,
                dataStore,
                mapper,
                mailService,
                notificationService,
                statsInvalidator,
                (runnable, initialDelay, period, unit) -> Bukkit.getAsyncScheduler()
                        .runAtFixedRate(plugin, _ -> runnable.run(), initialDelay, period, unit),
                Bukkit::getPlayer);
    }

    ScheduleManager(
            MailBox plugin,
            DataStore dataStore,
            StorageMapper mapper,
            MailServiceImpl mailService,
            NotificationService notificationService,
            Consumer<UUID> statsInvalidator,
            AsyncTaskScheduler asyncTaskScheduler,
            Function<UUID, @Nullable Player> onlinePlayerLookup) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.dataStore = Objects.requireNonNull(dataStore, "dataStore");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.mailService = Objects.requireNonNull(mailService, "mailService");
        this.notificationService = Objects.requireNonNull(notificationService, "notificationService");
        this.statsInvalidator = Objects.requireNonNull(statsInvalidator, "statsInvalidator");
        this.asyncTaskScheduler = Objects.requireNonNull(asyncTaskScheduler, "asyncTaskScheduler");
        this.onlinePlayerLookup = Objects.requireNonNull(onlinePlayerLookup, "onlinePlayerLookup");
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

        if (pollNotifications || runAutoSend) {
            task = asyncTaskScheduler.scheduleAtFixedRate(() -> {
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
            codExpireTask = asyncTaskScheduler.scheduleAtFixedRate(() -> {
                if (!processingExpiredCod.compareAndSet(false, true)) {
                    return;
                }
                try {
                    mailService.processExpiredCodMails();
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
            Player player = onlinePlayerLookup.apply(recipientId);
            if (player == null) {
                return;
            }
            UserStore userStore = dataStore.users();
            if (userStore == null) {
                dispatchPushNotification(recipientId, player, event.newMailCount());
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
                    Player currentPlayer = onlinePlayerLookup.apply(recipientId);
                    if (currentPlayer != null) {
                        dispatchPushNotification(recipientId, currentPlayer, event.newMailCount());
                    }
                });
            } catch (Exception e) {
                MailBox.logger().error("Failed to verify active user {} for push notification", recipientId, e);
            }
        }
    }

    private void dispatchPushNotification(UUID recipientId, Player player, int count) {
        try {
            notificationService.notifyNewMail(player, count);
        } catch (Exception e) {
            MailBox.logger().error("Failed to dispatch push mail notification for {}", recipientId, e);
        }
    }

    private void runPeriodicTick(boolean pollNotifications, boolean runAutoSend) {
        List<Player> onlinePlayers = List.copyOf(Bukkit.getOnlinePlayers());
        if (onlinePlayers.isEmpty()) {
            return;
        }

        Map<UUID, Player> playersById = new HashMap<>(onlinePlayers.size());
        List<UUID> onlineIds = new ArrayList<>(onlinePlayers.size());
        for (Player player : onlinePlayers) {
            UUID uuid = player.getUniqueId();
            playersById.put(uuid, player);
            onlineIds.add(uuid);
        }

        Map<UUID, MailUser> usersById = dataStore.users().getUsersByIds(onlineIds).join();

        if (pollNotifications) {
            List<UUID> activeOnlineIds = new ArrayList<>(onlineIds.size());
            for (UUID id : onlineIds) {
                if (usersById.get(id) instanceof PlayerUser playerUser && playerUser.isActive()) {
                    activeOnlineIds.add(id);
                }
            }
            if (!activeOnlineIds.isEmpty()) {
                Map<UUID, Integer> unreadNotificationCounts = dataStore.notifications()
                        .consumeUnreadNotificationCounts(activeOnlineIds)
                        .join();
                for (Map.Entry<UUID, Integer> entry : unreadNotificationCounts.entrySet()) {
                    int count = entry.getValue();
                    if (count <= 0) {
                        continue;
                    }
                    Player player = playersById.get(entry.getKey());
                    if (player != null) {
                        notificationService.notifyNewMail(player, count);
                    }
                }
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

        LocalDateTime now = LocalDateTime.now();
        List<MailTemplateImpl> templates = mapper.fromStoredTemplates(
                        templateStore.getActiveAutoSendTemplates(now).join())
                .stream()
                .filter(ScheduleManager::isValidAutoSendTemplate)
                .toList();
        if (templates.isEmpty()) {
            return;
        }

        List<UUID> templateIds = templates.stream().map(MailTemplateImpl::id).toList();
        Map<UserTemplateKey, LocalDateTime> deliveredTimes = templateStore
                .getUserTemplateTimesBatch(onlineIds, templateIds)
                .join();

        for (Player player : onlinePlayers) {
            if (!(usersById.get(player.getUniqueId()) instanceof PlayerUser playerMailUser)
                    || !playerMailUser.isActive()) {
                continue;
            }
            List<DueTemplate> dueTemplates = new ArrayList<>();
            for (MailTemplateImpl template : templates) {
                long intervalCount = template.intervalCount();
                UserTemplateKey key = new UserTemplateKey(
                        playerMailUser.id(), template.id(), (int) intervalCount);
                LocalDateTime deliveredAt = deliveredTimes.get(key);
                if (deliveredAt != null) {
                    Duration interval = template.interval();
                    if (interval == null || Duration.between(deliveredAt, now).compareTo(interval) < 0) {
                        continue;
                    }
                }
                dueTemplates.add(new DueTemplate(template, intervalCount));
            }
            if (dueTemplates.isEmpty()) {
                continue;
            }

            ThreadUtils.runSync(player, () -> {
                List<DueTemplate> permitted = new ArrayList<>();
                for (DueTemplate due : dueTemplates) {
                    String permission = due.template().permission();
                    if (permission == null || player.permissionValue(permission) == TriState.TRUE) {
                        permitted.add(due);
                    }
                }
                if (permitted.isEmpty()) {
                    return;
                }
                Bukkit.getAsyncScheduler().runNow(plugin, _ -> {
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

    private static boolean isValidAutoSendTemplate(MailTemplateImpl template) {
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
                && MailBox.config().cod.enabled
                && EconomyUtils.isAvailable();
    }

    public void checkNotify(Player player, PlayerUser user, boolean login) {
        LoginNotificationSummary summary = login
                ? dataStore.mails().getLoginNotificationSummary(user).join()
                : LoginNotificationSummary.EMPTY;
        int unreadNotifications = Optional.ofNullable(
                        dataStore.notifications().consumeUnreadNotificationCounts(List.of(user.id())).join()
                                .get(user.id()))
                .orElse(0);
        notificationService.notifyLogin(player, summary, unreadNotifications);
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
        ScheduledTask currentTask = task;
        if (currentTask != null) {
            task = null;
            currentTask.cancel();
        }
        ScheduledTask currentCodTask = codExpireTask;
        if (currentCodTask != null) {
            codExpireTask = null;
            currentCodTask.cancel();
        }
    }
}
