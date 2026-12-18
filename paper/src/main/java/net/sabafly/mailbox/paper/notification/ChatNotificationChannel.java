package net.sabafly.mailbox.paper.notification;

import net.sabafly.mailbox.api.extension.NotificationKind;

import net.sabafly.mailbox.api.extension.MailNotification;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.paper.utils.PlaceholderUtils;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;

/**
 * Built-in core {@link NotificationChannel} that delivers mail notifications
 * via player chat and sound effects.
 */
@NullMarked
public final class ChatNotificationChannel implements NotificationChannel {

    public static final String ID = "chat";

    private static final Sound NEW_MAIL_SOUND = Sound.sound()
            .type(Key.key("minecraft", "ui.toast.in"))
            .build();
    private static final Sound SUMMARY_CLICK_SOUND = Sound.sound()
            .type(Key.key("minecraft", "ui.button.click"))
            .pitch(2)
            .build();

    @FunctionalInterface
    public interface CountMessageRenderer {
        Component render(Player player, String template, long count);
    }

    @FunctionalInterface
    public interface HelpMessageRenderer {
        Component render(Player player, String template, String command);
    }

    private final Supplier<Messages> messagesSupplier;
    private final BiConsumer<Player, Runnable> syncRunner;
    private final CountMessageRenderer countRenderer;
    private final HelpMessageRenderer helpRenderer;

    public ChatNotificationChannel(Supplier<Messages> messagesSupplier) {
        this(
                messagesSupplier,
                ThreadUtils::runSync,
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

    public ChatNotificationChannel(
            Supplier<Messages> messagesSupplier,
            BiConsumer<Player, Runnable> syncRunner,
            CountMessageRenderer countRenderer,
            HelpMessageRenderer helpRenderer) {
        this.messagesSupplier = Objects.requireNonNull(messagesSupplier, "messagesSupplier");
        this.syncRunner = Objects.requireNonNull(syncRunner, "syncRunner");
        this.countRenderer = Objects.requireNonNull(countRenderer, "countRenderer");
        this.helpRenderer = Objects.requireNonNull(helpRenderer, "helpRenderer");
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Component displayName() {
        return miniMessage().deserialize(messagesSupplier.get().notifyChannelChatName);
    }

    @Override
    public int priority() {
        return 100;
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public boolean defaultEnabled() {
        return true;
    }

    @Override
    public void send(Player player, MailNotification notification) {
        sendBatch(player, List.of(notification));
    }

    @Override
    public void sendBatch(Player player, List<MailNotification> notifications) {
        if (notifications.isEmpty()) {
            return;
        }
        Messages msg = messagesSupplier.get();
        syncRunner.accept(player, () -> {
            if (!player.isOnline()) {
                return;
            }
            Sound sound = null;
            for (MailNotification notification : notifications) {
                String template = templateFor(notification.kind(), msg);
                player.sendMessage(countRenderer.render(player, template, notification.count()));
                if (sound == null) {
                    sound = notification.kind() == NotificationKind.NEW_MAIL
                            ? NEW_MAIL_SOUND
                            : SUMMARY_CLICK_SOUND;
                }
            }
            if (sound != null) {
                player.playSound(sound);
            }
            player.sendMessage(helpRenderer.render(player, msg.howToOpenMail, "/mail"));
        });
    }

    private static String templateFor(NotificationKind kind, Messages msg) {
        return switch (kind) {
            case NEW_MAIL -> msg.newMail;
            case UNREAD_MAIL -> msg.unreadMail;
            case UNRECEIVED_ATTACHMENT -> msg.unreceivedAttachment;
            case PENDING_COD_MAIL -> msg.pendingCodMail;
        };
    }
}
