package net.sabafly.mailbox.common.notification;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.extension.MailNotification;
import net.sabafly.mailbox.api.extension.NotificationChannel;
import net.sabafly.mailbox.api.extension.NotificationKind;
import net.sabafly.mailbox.common.configuration.Messages;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static net.kyori.adventure.text.minimessage.MiniMessage.miniMessage;

/**
 * Built-in platform-independent {@link NotificationChannel} that delivers mail
 * notifications via Adventure {@link Audience} chat messages and sound effects.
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
        Component render(UUID playerId, String template, long count);
    }

    @FunctionalInterface
    public interface HelpMessageRenderer {
        Component render(UUID playerId, String template, String command);
    }

    private final Supplier<Messages> messagesSupplier;
    private final Function<UUID, Optional<Audience>> audienceLookup;
    private final BiConsumer<UUID, Runnable> syncRunner;
    private final CountMessageRenderer countRenderer;
    private final HelpMessageRenderer helpRenderer;

    public ChatNotificationChannel(
            Supplier<Messages> messagesSupplier,
            Function<UUID, Optional<Audience>> audienceLookup,
            BiConsumer<UUID, Runnable> syncRunner,
            CountMessageRenderer countRenderer,
            HelpMessageRenderer helpRenderer) {
        this.messagesSupplier = Objects.requireNonNull(messagesSupplier, "messagesSupplier");
        this.audienceLookup = Objects.requireNonNull(audienceLookup, "audienceLookup");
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
    public void send(UUID playerId, MailNotification notification) {
        sendBatch(playerId, List.of(notification));
    }

    @Override
    public void sendBatch(UUID playerId, List<MailNotification> notifications) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(notifications, "notifications");
        if (notifications.isEmpty()) {
            return;
        }
        Messages msg = messagesSupplier.get();
        syncRunner.accept(playerId, () -> {
            Optional<Audience> audienceOpt = audienceLookup.apply(playerId);
            if (audienceOpt.isEmpty()) {
                return;
            }
            Audience audience = audienceOpt.get();
            Sound sound = null;
            for (MailNotification notification : notifications) {
                String template = templateFor(notification.kind(), msg);
                audience.sendMessage(countRenderer.render(playerId, template, notification.count()));
                if (sound == null) {
                    sound = notification.kind() == NotificationKind.NEW_MAIL
                            ? NEW_MAIL_SOUND
                            : SUMMARY_CLICK_SOUND;
                }
            }
            if (sound != null) {
                audience.playSound(sound);
            }
            audience.sendMessage(helpRenderer.render(playerId, msg.howToOpenMail, "/mail"));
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
