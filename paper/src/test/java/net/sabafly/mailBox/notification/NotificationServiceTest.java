package net.sabafly.mailBox.notification;

import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.configuration.Messages;
import net.sabafly.mailBox.database.Database;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class NotificationServiceTest {

    private Config config;
    private Messages messages;
    private AtomicReference<ToastNotifier> notifierRef;
    private List<ToastCall> toastCalls;
    private AtomicInteger lastDelayedTicks;
    private List<Runnable> delayedTasks;
    private NotificationService service;
    private Player player;

    private record ToastCall(String title, String icon, ToastFrame frame) {
    }

    @BeforeEach
    void setUp() {
        config = new Config();
        messages = new Messages();
        toastCalls = new ArrayList<>();
        delayedTasks = new ArrayList<>();
        lastDelayedTicks = new AtomicInteger(-1);
        notifierRef = new AtomicReference<>(ToastNotifier.NO_OP);

        player = Mockito.mock(Player.class);
        when(player.isOnline()).thenReturn(true);

        service = new NotificationService(
                () -> config,
                () -> messages,
                notifierRef::get,
                (_, task) -> task.run(),
                (_, ticks, task) -> {
                    lastDelayedTicks.set(ticks);
                    delayedTasks.add(task);
                },
                (_, template, count) -> MiniMessage.miniMessage().deserialize(
                        template,
                        TagResolver.builder().tag("count", Tag.inserting(Component.text(count))).build()),
                (_, template, command) -> MiniMessage.miniMessage().deserialize(
                        template,
                        TagResolver.builder().tag("command", Tag.inserting(Component.text(command))).build()));
    }

    private ToastNotifier availableNotifier(boolean succeed) {
        return new ToastNotifier() {
            @Override
            public boolean isAvailable() {
                return true;
            }

            @Override
            public boolean sendToast(Player p, Component title, String iconKey, ToastFrame frame) {
                toastCalls.add(new ToastCall(
                        MiniMessage.miniMessage().serialize(title),
                        iconKey,
                        frame));
                return succeed;
            }
        };
    }

    @Test
    void bothModeSendsChatAndToastAndSuppressesDuplicateToastSound() {
        config.notification.mode = Config.NotificationConfig.Mode.BOTH;
        notifierRef.set(availableNotifier(true));

        service.notifyNewMail(player, 2);

        assertEquals(1, toastCalls.size());
        assertEquals("writable_book", toastCalls.getFirst().icon());
        assertEquals(ToastFrame.TASK, toastCalls.getFirst().frame());
        // Chat message + howToOpenMail
        verify(player, times(2)).sendMessage(any(Component.class));
        // Client plays toast sound itself, so server skips UI_TOAST_IN
        verify(player, never()).playSound(any(Sound.class));
    }

    @Test
    void toastModeWithAvailableNotifierSuppressesChat() {
        config.notification.mode = Config.NotificationConfig.Mode.TOAST;
        notifierRef.set(availableNotifier(true));

        service.notifyNewMail(player, 3);

        assertEquals(1, toastCalls.size());
        verify(player, never()).sendMessage(any(Component.class));
        verify(player, never()).playSound(any(Sound.class));
    }

    @Test
    void toastModeFallsBackToChatWhenPacketEventsAbsent() {
        config.notification.mode = Config.NotificationConfig.Mode.TOAST;
        notifierRef.set(ToastNotifier.NO_OP);

        service.notifyNewMail(player, 1);

        assertTrue(toastCalls.isEmpty());
        verify(player, times(2)).sendMessage(any(Component.class));
        verify(player, times(1)).playSound(any(Sound.class));
    }

    @Test
    void toastModeFallsBackToChatWhenSendToastFailsAtRuntime() {
        config.notification.mode = Config.NotificationConfig.Mode.TOAST;
        notifierRef.set(availableNotifier(false));

        service.notifyNewMail(player, 1);

        assertEquals(1, toastCalls.size());
        verify(player, times(2)).sendMessage(any(Component.class));
        verify(player, times(1)).playSound(any(Sound.class));
    }

    @Test
    void chatModeNeverInvokesToastNotifierEvenWhenAvailable() {
        config.notification.mode = Config.NotificationConfig.Mode.CHAT;
        notifierRef.set(availableNotifier(true));

        service.notifyNewMail(player, 4);

        assertTrue(toastCalls.isEmpty());
        verify(player, times(2)).sendMessage(any(Component.class));
        verify(player, times(1)).playSound(any(Sound.class));
    }

    @Test
    void perTypeToastToggleSkipsDisabledTypeWhileSendingOthers() {
        config.notification.mode = Config.NotificationConfig.Mode.BOTH;
        config.notification.toast.unreadMail.enabled = false;
        notifierRef.set(availableNotifier(true));

        var summary = new Database.LoginNotificationSummary(2, 1, 1);
        service.notifyLogin(player, summary, 1);

        // Chat sent immediately: 3 summary + 1 newMail + 1 howToOpenMail = 5 messages
        verify(player, times(5)).sendMessage(any(Component.class));
        assertEquals(20, lastDelayedTicks.get());
        assertEquals(1, delayedTasks.size());
        assertTrue(toastCalls.isEmpty());

        delayedTasks.getFirst().run();
        // Only unreceivedAttachment, pendingCodMail, and newMail (unreadMail was disabled)
        assertEquals(3, toastCalls.size());
        assertEquals(List.of("chest", "gold_ingot", "writable_book"),
                toastCalls.stream().map(ToastCall::icon).toList());
    }

    @Test
    void notifyLoginSchedulesToastsAndFallsBackOnRuntimeFailureInToastMode() {
        config.notification.mode = Config.NotificationConfig.Mode.TOAST;
        config.notification.toast.loginDelayTicks = 30;
        notifierRef.set(availableNotifier(false));

        var summary = new Database.LoginNotificationSummary(1, 0, 1);
        service.notifyLogin(player, summary, 0);

        verify(player, never()).sendMessage(any(Component.class));
        assertEquals(30, lastDelayedTicks.get());
        assertEquals(1, delayedTasks.size());

        delayedTasks.getFirst().run();
        assertEquals(2, toastCalls.size());
        // 2 fallback chat messages + 1 howToOpenMail
        verify(player, times(3)).sendMessage(any(Component.class));
        verify(player, times(2)).playSound(any(Sound.class));
    }
}
