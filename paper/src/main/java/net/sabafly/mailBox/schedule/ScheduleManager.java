package net.sabafly.mailBox.schedule;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.utils.EconomyUtils;
import net.sabafly.mailBox.database.Database;
import net.sabafly.mailBox.mail.MailImpl;
import net.sabafly.mailBox.mail.MailTemplateImpl;
import net.sabafly.mailBox.mail.PlayerMailUser;
import net.sabafly.mailBox.notification.NotificationService;
import net.sabafly.mailBox.service.MailServiceImpl;
import net.sabafly.mailBox.utils.ThreadUtils;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.model.MailUser;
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

import static net.sabafly.mailBox.MailBox.database;

@NullMarked
public class ScheduleManager {

    private final MailBox plugin;
    private final MailServiceImpl mailService;
    private final NotificationService notificationService;
    private final Consumer<UUID> statsInvalidator;
    private @Nullable ScheduledTask task;
    private @Nullable ScheduledTask codExpireTask;
    private final AtomicBoolean processingSchedule = new AtomicBoolean(false);
    private final AtomicBoolean processingExpiredCod = new AtomicBoolean(false);

    private record DueTemplate(MailTemplateImpl template, long intervalCount) {
    }

    public ScheduleManager(
            MailBox plugin,
            MailServiceImpl mailService,
            NotificationService notificationService,
            Consumer<UUID> statsInvalidator) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.mailService = Objects.requireNonNull(mailService, "mailService");
        this.notificationService = Objects.requireNonNull(notificationService, "notificationService");
        this.statsInvalidator = Objects.requireNonNull(statsInvalidator, "statsInvalidator");
    }

    public void start() {
        task = Bukkit.getAsyncScheduler().runAtFixedRate(plugin, _ -> {
            if (!processingSchedule.compareAndSet(false, true)) {
                return;
            }
            try {
                runPeriodicTick();
            } catch (Exception e) {
                MailBox.logger().error("Failed to run periodic mail schedule", e);
            } finally {
                processingSchedule.set(false);
            }
        }, 0, 1, TimeUnit.SECONDS);

        codExpireTask = Bukkit.getAsyncScheduler().runAtFixedRate(plugin, _ -> {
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
    }

    private void runPeriodicTick() {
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

        Map<UUID, Integer> unreadNotificationCounts = database().consumeUnreadNotificationCounts(onlineIds);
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

        LocalDateTime now = LocalDateTime.now();
        List<MailTemplateImpl> templates = database().getActiveAutoSendTemplates(now).stream()
                .filter(ScheduleManager::isValidAutoSendTemplate)
                .toList();
        if (templates.isEmpty()) {
            return;
        }

        Map<UUID, MailUser> usersById = database().getUsersByIds(onlineIds);
        List<UUID> templateIds = templates.stream().map(MailTemplateImpl::id).toList();
        Map<Database.UserTemplateKey, LocalDateTime> deliveredTimes = database()
                .getUserTemplateTimesBatch(onlineIds, templateIds);

        for (Player player : onlinePlayers) {
            if (!(usersById.get(player.getUniqueId()) instanceof PlayerMailUser playerMailUser)) {
                continue;
            }
            List<DueTemplate> dueTemplates = new ArrayList<>();
            for (MailTemplateImpl template : templates) {
                long intervalCount = template.intervalCount();
                Database.UserTemplateKey key = new Database.UserTemplateKey(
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
                    for (DueTemplate due : permitted) {
                        MailImpl mail = due.template().createAutoSendMail(playerMailUser, due.intervalCount());
                        if (database().tryDeliverAutoSendMail(
                                playerMailUser, due.template(), (int) due.intervalCount(), mail)) {
                            statsInvalidator.accept(playerMailUser.id());
                        }
                    }
                });
            });
        }
    }

    private static boolean isValidAutoSendTemplate(MailTemplateImpl template) {
        if (template.codPrice() <= 0.0) {
            return true;
        }
        return !template.attachmentsInternal().isEmpty()
                && template.attachmentsInternal().stream().noneMatch(a -> a.getType().equals(AttachmentType.CURRENCY))
                && MailBox.config().cod.enabled
                && EconomyUtils.isAvailable();
    }

    public void checkNotify(Player player, PlayerMailUser user, boolean login) {
        Database.LoginNotificationSummary summary = login
                ? database().getLoginNotificationSummary(user)
                : new Database.LoginNotificationSummary(0, 0, 0);
        int unreadNotifications = Optional.ofNullable(
                database().consumeUnreadNotificationCounts(List.of(user.id())).get(user.id()))
                .orElse(0);
        notificationService.notifyLogin(player, summary, unreadNotifications);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (codExpireTask != null) {
            codExpireTask.cancel();
            codExpireTask = null;
        }
    }
}
