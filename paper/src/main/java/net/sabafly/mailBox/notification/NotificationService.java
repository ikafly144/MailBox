package net.sabafly.mailBox.notification;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.configuration.Config.NotificationConfig.Mode;
import net.sabafly.mailBox.configuration.Messages;
import net.sabafly.mailBox.database.Database;
import net.sabafly.mailBox.utils.PlaceholderUtils;
import net.sabafly.mailBox.utils.ThreadUtils;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Coordinates mail notifications across chat and optional PacketEvents toast popups,
 * automatically falling back to chat when toasts are unavailable or fail.
 */
@NullMarked
public class NotificationService {

    private static final Sound NEW_MAIL_SOUND = Sound.sound()
            .type(Key.key("minecraft", "ui.toast.in"))
            .build();
    private static final Sound SUMMARY_CLICK_SOUND = Sound.sound()
            .type(Key.key("minecraft", "ui.button.click"))
            .pitch(2)
            .build();

    public enum NotificationKind {
        NEW_MAIL,
        UNREAD_MAIL,
        UNRECEIVED_ATTACHMENT,
        PENDING_COD_MAIL
    }

    @FunctionalInterface
    public interface DelayedPlayerRunner {
        void runDelayed(Player player, int delayTicks, Runnable task);
    }

    @FunctionalInterface
    public interface CountMessageRenderer {
        Component render(Player player, String template, long count);
    }

    @FunctionalInterface
    public interface HelpMessageRenderer {
        Component render(Player player, String template, String command);
    }

    private record PendingNotification(
            NotificationKind kind,
            long count,
            String chatTemplate,
            String toastTemplate,
            Sound chatSound,
            Config.ToastEntryConfig toastEntry,
            boolean wantToast,
            boolean wantChat) {
    }

    private final Supplier<Config> configSupplier;
    private final Supplier<Messages> messagesSupplier;
    private final Supplier<ToastNotifier> toastNotifierSupplier;
    private final BiConsumer<Player, Runnable> syncRunner;
    private final DelayedPlayerRunner delayedRunner;
    private final CountMessageRenderer countRenderer;
    private final HelpMessageRenderer helpRenderer;

    public NotificationService(
            Plugin plugin,
            Supplier<Config> configSupplier,
            Supplier<Messages> messagesSupplier,
            Supplier<ToastNotifier> toastNotifierSupplier) {
        this(
                configSupplier,
                messagesSupplier,
                toastNotifierSupplier,
                ThreadUtils::runSync,
                (player, delayTicks, task) -> {
                    if (delayTicks > 0) {
                        player.getScheduler().runDelayed(plugin, _ -> task.run(), null, delayTicks);
                    } else {
                        ThreadUtils.runSync(player, task);
                    }
                },
                (player, template, count) -> PlaceholderUtils.deserialize(
                        player,
                        template,
                        TagResolver.builder().tag("count", Tag.inserting(Component.text(count))).build())
                        .asComponent(),
                (player, template, command) -> PlaceholderUtils.deserialize(
                        player,
                        template,
                        TagResolver.builder().tag("command", Tag.inserting(Component.text(command))).build())
                        .asComponent());
    }

    public NotificationService(
            Supplier<Config> configSupplier,
            Supplier<Messages> messagesSupplier,
            Supplier<ToastNotifier> toastNotifierSupplier,
            BiConsumer<Player, Runnable> syncRunner,
            DelayedPlayerRunner delayedRunner,
            CountMessageRenderer countRenderer,
            HelpMessageRenderer helpRenderer) {
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.messagesSupplier = Objects.requireNonNull(messagesSupplier, "messagesSupplier");
        this.toastNotifierSupplier = Objects.requireNonNull(toastNotifierSupplier, "toastNotifierSupplier");
        this.syncRunner = Objects.requireNonNull(syncRunner, "syncRunner");
        this.delayedRunner = Objects.requireNonNull(delayedRunner, "delayedRunner");
        this.countRenderer = Objects.requireNonNull(countRenderer, "countRenderer");
        this.helpRenderer = Objects.requireNonNull(helpRenderer, "helpRenderer");
    }

    public void notifyNewMail(Player player, int count) {
        if (count <= 0) {
            return;
        }
        Config cfg = configSupplier.get();
        Messages msg = messagesSupplier.get();
        ToastNotifier notifier = toastNotifierSupplier.get();
        PendingNotification item = buildNotification(NotificationKind.NEW_MAIL, count, cfg, msg, notifier);

        syncRunner.accept(player, () -> {
            if (!player.isOnline()) {
                return;
            }
            boolean toastSent = false;
            if (item.wantToast()) {
                Component title = countRenderer.render(player, item.toastTemplate(), item.count());
                toastSent = notifier.sendToast(player, title, item.toastEntry().icon, item.toastEntry().frame);
            }
            boolean sendChat = item.wantChat() || !toastSent;
            if (sendChat) {
                player.sendMessage(countRenderer.render(player, item.chatTemplate(), item.count()));
                if (!toastSent) {
                    player.playSound(item.chatSound());
                }
                player.sendMessage(helpRenderer.render(player, msg.howToOpenMail, "/mail"));
            }
        });
    }

    public void notifyLogin(Player player, Database.LoginNotificationSummary summary, int unreadNotifications) {
        Config cfg = configSupplier.get();
        Messages msg = messagesSupplier.get();
        ToastNotifier notifier = toastNotifierSupplier.get();

        List<PendingNotification> items = new ArrayList<>(4);
        if (summary.unreadMails() > 0) {
            items.add(buildNotification(NotificationKind.UNREAD_MAIL, summary.unreadMails(), cfg, msg, notifier));
        }
        if (summary.unclaimedAttachments() > 0) {
            items.add(buildNotification(
                    NotificationKind.UNRECEIVED_ATTACHMENT, summary.unclaimedAttachments(), cfg, msg, notifier));
        }
        if (summary.pendingCodMails() > 0) {
            items.add(buildNotification(NotificationKind.PENDING_COD_MAIL, summary.pendingCodMails(), cfg, msg, notifier));
        }
        if (unreadNotifications > 0) {
            items.add(buildNotification(NotificationKind.NEW_MAIL, unreadNotifications, cfg, msg, notifier));
        }
        if (items.isEmpty()) {
            return;
        }

        List<PendingNotification> chatItems = items.stream().filter(PendingNotification::wantChat).toList();
        List<PendingNotification> toastItems = items.stream().filter(PendingNotification::wantToast).toList();

        if (!chatItems.isEmpty()) {
            syncRunner.accept(player, () -> {
                if (!player.isOnline()) {
                    return;
                }
                for (PendingNotification item : chatItems) {
                    player.sendMessage(countRenderer.render(player, item.chatTemplate(), item.count()));
                    // Client automatically plays UI_TOAST_IN when displaying an advancement toast
                    if (item.kind() != NotificationKind.NEW_MAIL || !item.wantToast()) {
                        player.playSound(item.chatSound());
                    }
                }
                player.sendMessage(helpRenderer.render(player, msg.howToOpenMail, "/mail"));
            });
        }

        if (!toastItems.isEmpty()) {
            int delayTicks = cfg.notification != null && cfg.notification.toast != null
                    ? Math.max(0, cfg.notification.toast.loginDelayTicks)
                    : 0;
            Runnable toastTask = () -> {
                if (!player.isOnline()) {
                    return;
                }
                boolean fallbackChatSent = false;
                for (PendingNotification item : toastItems) {
                    Component title = countRenderer.render(player, item.toastTemplate(), item.count());
                    boolean sent = notifier.sendToast(player, title, item.toastEntry().icon, item.toastEntry().frame);
                    if (!sent && !item.wantChat()) {
                        player.sendMessage(countRenderer.render(player, item.chatTemplate(), item.count()));
                        player.playSound(item.chatSound());
                        fallbackChatSent = true;
                    }
                }
                if (fallbackChatSent && chatItems.isEmpty()) {
                    player.sendMessage(helpRenderer.render(player, msg.howToOpenMail, "/mail"));
                }
            };
            if (delayTicks > 0) {
                delayedRunner.runDelayed(player, delayTicks, toastTask);
            } else {
                syncRunner.accept(player, toastTask);
            }
        }
    }

    private PendingNotification buildNotification(
            NotificationKind kind,
            long count,
            Config cfg,
            Messages msg,
            ToastNotifier notifier) {
        Config.NotificationConfig notifCfg = cfg.notification != null ? cfg.notification : new Config.NotificationConfig();
        Mode mode = notifCfg.mode != null ? notifCfg.mode : Mode.BOTH;
        Config.ToastConfig toastCfg = notifCfg.toast != null ? notifCfg.toast : new Config.ToastConfig();
        Config.ToastEntryConfig entry = entryFor(toastCfg, kind);

        boolean wantToast = (mode == Mode.TOAST || mode == Mode.BOTH)
                && toastCfg.enabled
                && entry.enabled
                && notifier.isAvailable();
        boolean wantChat = (mode == Mode.CHAT || mode == Mode.BOTH) || !wantToast;

        return switch (kind) {
            case NEW_MAIL -> new PendingNotification(
                    kind,
                    count,
                    msg.newMail,
                    msg.toastNewMail,
                    NEW_MAIL_SOUND,
                    entry,
                    wantToast,
                    wantChat);
            case UNREAD_MAIL -> new PendingNotification(
                    kind,
                    count,
                    msg.unreadMail,
                    msg.toastUnreadMail,
                    SUMMARY_CLICK_SOUND,
                    entry,
                    wantToast,
                    wantChat);
            case UNRECEIVED_ATTACHMENT -> new PendingNotification(
                    kind,
                    count,
                    msg.unreceivedAttachment,
                    msg.toastUnreceivedAttachment,
                    SUMMARY_CLICK_SOUND,
                    entry,
                    wantToast,
                    wantChat);
            case PENDING_COD_MAIL -> new PendingNotification(
                    kind,
                    count,
                    msg.pendingCodMail,
                    msg.toastPendingCodMail,
                    SUMMARY_CLICK_SOUND,
                    entry,
                    wantToast,
                    wantChat);
        };
    }

    private static Config.ToastEntryConfig entryFor(Config.ToastConfig toastCfg, NotificationKind kind) {
        Config.ToastEntryConfig entry = switch (kind) {
            case NEW_MAIL -> toastCfg.newMail;
            case UNREAD_MAIL -> toastCfg.unreadMail;
            case UNRECEIVED_ATTACHMENT -> toastCfg.unreceivedAttachment;
            case PENDING_COD_MAIL -> toastCfg.pendingCodMail;
        };
        return entry != null ? entry : new Config.ToastEntryConfig();
    }
}
