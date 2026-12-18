package net.sabafly.mailbox.common.notification;

import net.sabafly.mailbox.api.extension.NotificationKind;

import net.sabafly.mailbox.api.extension.MailNotification;

import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.api.storage.LoginNotificationSummary;
import net.kyori.adventure.audience.Audience;
import net.sabafly.mailbox.api.extension.NotificationChannel;
import java.util.Optional;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class NotificationServiceTest {

    private static final class InMemoryPreferenceStore implements NotificationService.PreferenceStore {
        private final Map<UUID, Map<String, Boolean>> data = new ConcurrentHashMap<>();

        @Override
        public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
            return CompletableFuture.completedFuture(new HashMap<>(data.getOrDefault(playerId, Map.of())));
        }

        @Override
        public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
            data.computeIfAbsent(playerId, _ -> new ConcurrentHashMap<>())
                    .put(channelId.toLowerCase(Locale.ROOT), enabled);
            return CompletableFuture.completedFuture(null);
        }

        Boolean get(UUID playerId, String channelId) {
            return data.getOrDefault(playerId, Map.of()).get(channelId.toLowerCase(Locale.ROOT));
        }
    }

    private static final class TestPermissions implements BiFunction<UUID, String, TriState> {
        private final Map<UUID, Map<String, TriState>> overrides = new ConcurrentHashMap<>();

        void set(UUID playerId, String node, TriState value) {
            overrides.computeIfAbsent(playerId, _ -> new ConcurrentHashMap<>()).put(node, value);
        }

        @Override
        public TriState apply(UUID playerId, String node) {
            Map<String, TriState> map = overrides.get(playerId);
            if (map != null && map.containsKey(node)) {
                return map.get(node);
            }
            if ("mailbox.notification.channel.*".equals(node)) {
                return TriState.TRUE;
            }
            return TriState.NOT_SET;
        }
    }

    private static NotificationService newService(
            java.util.function.Supplier<Config> cfg,
            java.util.function.Supplier<Messages> msg,
            java.util.function.Supplier<List<NotificationChannel>> channels,
            NotificationService.PreferenceStore store,
            TestPermissions perms) {
        return new NotificationService(cfg, msg, channels, store, perms);
    }

    private static NotificationService newService(
            java.util.function.Supplier<Config> cfg,
            java.util.function.Supplier<Messages> msg,
            java.util.function.Supplier<List<NotificationChannel>> channels,
            NotificationService.PreferenceStore store) {
        return newService(cfg, msg, channels, store, new TestPermissions());
    }

    @Test
    void dispatchesIndependentlyAcrossEnabledChannelsWithoutFallbackOnFailure() {
        Config cfg = new Config();
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();
        var store = new InMemoryPreferenceStore();

        List<MailNotification> receivedByChat = new ArrayList<>();
        NotificationChannel chat = new NotificationChannel() {
            @Override
            public String id() { return "chat"; }
            @Override
            public Component displayName() { return Component.text("Chat"); }
            @Override
            public boolean isAvailable() { return true; }
            @Override
            public boolean defaultEnabled() { return false; } // off by default
            @Override
            public void send(UUID p, MailNotification n) { receivedByChat.add(n); }
        };

        NotificationChannel failingToast = new NotificationChannel() {
            @Override
            public String id() { return "toast"; }
            @Override
            public Component displayName() { return Component.text("Toast"); }
            @Override
            public boolean isAvailable() { return true; }
            @Override
            public boolean defaultEnabled() { return true; }
            @Override
            public void send(UUID p, MailNotification n) { throw new RuntimeException("boom"); }
        };

        var service = newService(() -> cfg, () -> msg, () -> List.of(chat, failingToast), store);
        service.notifyNewMail(player, 2);

        // Failing toast must NOT fall back to disabled chat channel
        assertTrue(receivedByChat.isEmpty());
    }

    @Test
    void respectsPrecedenceServerConfigOverPlayerPreferenceOverChannelDefault() {
        Config cfg = new Config();
        cfg.notification.channels.put("discord", new Config.ChannelConfig(true));
        cfg.notification.channels.put("blocked", new Config.ChannelConfig(false));
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();
        var store = new InMemoryPreferenceStore();

        List<String> deliveries = new ArrayList<>();
        NotificationChannel optInDiscord = stubChannel("discord", false, true, deliveries);
        NotificationChannel blocked = stubChannel("blocked", true, true, deliveries);
        NotificationChannel chat = stubChannel("chat", true, true, deliveries);

        var service = newService(() -> cfg, () -> msg, () -> List.of(chat, optInDiscord, blocked), store);

        // Initially: chat (default true) sends; discord (default false) and blocked (server false) do not
        service.notifyNewMail(player, 1);
        assertEquals(List.of("chat"), deliveries);

        // Player disables chat and enables discord
        deliveries.clear();
        store.setPreference(player, "chat", false).join();
        store.setPreference(player, "discord", true).join();
        store.setPreference(player, "blocked", true).join();

        service.notifyNewMail(player, 1);
        // Server-disabled channel remains blocked even with player preference = true
        assertEquals(List.of("discord"), deliveries);
    }

    @Test
    void perKindChannelConfigFiltersLoginNotificationsIndependently() {
        Config cfg = new Config();
        Config.ChannelConfig chatCfg = new Config.ChannelConfig(true);
        chatCfg.unreadMail = false;
        cfg.notification.channels.put("chat", chatCfg);

        Messages msg = new Messages();
        UUID player = UUID.randomUUID();
        var store = new InMemoryPreferenceStore();

        List<NotificationKind> receivedKinds = new ArrayList<>();
        NotificationChannel chat = new NotificationChannel() {
            @Override
            public String id() { return "chat"; }
            @Override
            public Component displayName() { return Component.text("Chat"); }
            @Override
            public boolean isAvailable() { return true; }
            @Override
            public void send(UUID p, MailNotification n) { receivedKinds.add(n.kind()); }
            @Override
            public void sendBatch(UUID p, List<MailNotification> ns) {
                ns.forEach(n -> receivedKinds.add(n.kind()));
            }
        };

        var service = newService(() -> cfg, () -> msg, () -> List.of(chat), store);
        service.notifyLogin(player, new LoginNotificationSummary(3, 2, 1), 0);

        assertEquals(List.of(NotificationKind.UNRECEIVED_ATTACHMENT, NotificationKind.PENDING_COD_MAIL), receivedKinds);
    }

    @Test
    void requestEnableSupportsActivatedPendingAndDeniedFlowsAndDisableHook() {
        Config cfg = new Config();
        cfg.notification.channels.put("instant", new Config.ChannelConfig(true));
        cfg.notification.channels.put("discord", new Config.ChannelConfig(true));
        cfg.notification.channels.put("denied", new Config.ChannelConfig(true));
        cfg.notification.channels.put("server_off", new Config.ChannelConfig(false));

        Messages msg = new Messages();
        UUID player = UUID.randomUUID();
        var store = new InMemoryPreferenceStore();

        AtomicBoolean disabledHookCalled = new AtomicBoolean(false);
        NotificationChannel instant = new NotificationChannel() {
            @Override
            public String id() { return "instant"; }
            @Override
            public Component displayName() { return Component.text("Instant"); }
            @Override
            public boolean isAvailable() { return true; }
            @Override
            public boolean defaultEnabled() { return false; }
            @Override
            public void send(UUID p, MailNotification n) {}
            @Override
            public void onDisableForPlayer(UUID p) { disabledHookCalled.set(true); }
        };

        AtomicReference<NotificationChannel.ActivationContext> pendingContext = new AtomicReference<>();
        NotificationChannel discord = new NotificationChannel() {
            @Override
            public String id() { return "discord"; }
            @Override
            public Component displayName() { return Component.text("Discord"); }
            @Override
            public boolean isAvailable() { return true; }
            @Override
            public boolean defaultEnabled() { return false; }
            @Override
            public void send(UUID p, MailNotification n) {}
            @Override
            public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                pendingContext.set(context);
                return CompletableFuture.completedFuture(
                        ActivationResult.pending(Component.text("Click link to verify Discord")));
            }
        };

        NotificationChannel denied = new NotificationChannel() {
            @Override
            public String id() { return "denied"; }
            @Override
            public Component displayName() { return Component.text("Denied"); }
            @Override
            public boolean isAvailable() { return true; }
            @Override
            public boolean defaultEnabled() { return false; }
            @Override
            public void send(UUID p, MailNotification n) {}
            @Override
            public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                return CompletableFuture.completedFuture(
                        ActivationResult.denied(Component.text("Missing permission")));
            }
        };

        NotificationChannel serverOff = stubChannel("server_off", false, true, new ArrayList<>());

        var service = newService(
                () -> cfg,
                () -> msg,
                () -> List.of(instant, discord, denied, serverOff),
                store);

        // 1. Instant activation persists immediately
        var r1 = service.requestEnableChannel(player, "instant", null).join();
        assertEquals(NotificationChannel.ActivationResult.Status.ACTIVATED, r1.status());
        assertEquals(Boolean.TRUE, store.get(player, "instant"));

        // 2. Pending registration flow does NOT enable until completeActivation() is called
        var r2 = service.requestEnableChannel(player, "discord", null).join();
        assertEquals(NotificationChannel.ActivationResult.Status.PENDING, r2.status());
        assertNull(store.get(player, "discord"));
        assertNotNull(pendingContext.get());
        pendingContext.get().completeActivation().join();
        assertEquals(Boolean.TRUE, store.get(player, "discord"));

        // 3. Denied channel stays unset
        var r3 = service.requestEnableChannel(player, "denied", null).join();
        assertEquals(NotificationChannel.ActivationResult.Status.DENIED, r3.status());
        assertNull(store.get(player, "denied"));

        // 4. Server-disabled channel is denied
        var r4 = service.requestEnableChannel(player, "server_off", null).join();
        assertEquals(NotificationChannel.ActivationResult.Status.DENIED, r4.status());

        // 5. Disable invokes hook and persists false
        assertTrue(service.disableChannel(player, "instant").join());
        assertEquals(Boolean.FALSE, store.get(player, "instant"));
        assertTrue(disabledHookCalled.get());
    }

    @Test
    void disableInvalidatesPendingAndDelayedActivationRequests() {
        Config cfg = new Config();
        Messages msg = new Messages();
        InMemoryPreferenceStore store = new InMemoryPreferenceStore();
        UUID player = UUID.randomUUID();

        AtomicReference<NotificationChannel.ActivationContext> pendingCtx = new AtomicReference<>();
        CompletableFuture<NotificationChannel.ActivationResult> delayedFlow = new CompletableFuture<>();
        NotificationChannel pendingChannel = new NotificationChannel() {
            @Override public String id() { return "discord"; }
            @Override public Component displayName() { return Component.text("Discord"); }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean defaultEnabled() { return false; }
            @Override public void send(UUID p, MailNotification n) {}
            @Override public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                pendingCtx.set(context);
                return CompletableFuture.completedFuture(ActivationResult.pending(null));
            }
        };
        NotificationChannel delayedChannel = new NotificationChannel() {
            @Override public String id() { return "delayed"; }
            @Override public Component displayName() { return Component.text("Delayed"); }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean defaultEnabled() { return false; }
            @Override public void send(UUID p, MailNotification n) {}
            @Override public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                return delayedFlow;
            }
        };

        var service = newService(() -> cfg, () -> msg, () -> List.of(pendingChannel, delayedChannel), store);

        // Pending request followed by disable -> stale completeActivation() must NOT re-enable
        assertEquals(NotificationChannel.ActivationResult.Status.PENDING,
                service.requestEnableChannel(player, "discord", null).join().status());
        assertTrue(service.disableChannel(player, "discord").join());
        assertEquals(Boolean.FALSE, store.get(player, "discord"));
        assertFalse(pendingCtx.get().completeActivation().join(),
                "Stale completeActivation() must return false to caller");
        assertEquals(Boolean.FALSE, store.get(player, "discord"));

        // A fresh request started AFTER disable can enable normally
        assertEquals(NotificationChannel.ActivationResult.Status.PENDING,
                service.requestEnableChannel(player, "discord", null).join().status());
        assertTrue(pendingCtx.get().completeActivation().join(),
                "Valid completeActivation() must return true to caller");
        assertEquals(Boolean.TRUE, store.get(player, "discord"));

        // Delayed ACTIVATED flow invalidated by disable must NOT re-enable
        CompletableFuture<NotificationChannel.ActivationResult> enableFuture =
                service.requestEnableChannel(player, "delayed", null);
        assertTrue(service.disableChannel(player, "delayed").join());
        delayedFlow.complete(NotificationChannel.ActivationResult.activated());
        assertEquals(NotificationChannel.ActivationResult.Status.DENIED, enableFuture.join().status());
        assertEquals(Boolean.FALSE, store.get(player, "delayed"));

        // Delayed PENDING flow invalidated by disable must also be rejected as DENIED
        CompletableFuture<NotificationChannel.ActivationResult> delayedPendingFlow = new CompletableFuture<>();
        NotificationChannel delayedPendingChannel = new NotificationChannel() {
            @Override public String id() { return "delayed_pending"; }
            @Override public Component displayName() { return Component.text("DelayedPending"); }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean defaultEnabled() { return false; }
            @Override public void send(UUID p, MailNotification n) {}
            @Override public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                return delayedPendingFlow;
            }
        };
        var pendingService = newService(() -> cfg, () -> msg, () -> List.of(delayedPendingChannel), store);
        CompletableFuture<NotificationChannel.ActivationResult> pendingFuture =
                pendingService.requestEnableChannel(player, "delayed_pending", null);
        assertTrue(pendingService.disableChannel(player, "delayed_pending").join());
        delayedPendingFlow.complete(NotificationChannel.ActivationResult.pending(null));
        assertEquals(NotificationChannel.ActivationResult.Status.DENIED, pendingFuture.join().status());
    }

    @Test
    void allowsDisablingUnavailableChannelIsolatesAvailabilityExceptionsAndSkipsOnLoadError() {
        Config cfg = new Config();
        Messages msg = new Messages();
        InMemoryPreferenceStore store = new InMemoryPreferenceStore();
        UUID player = UUID.randomUUID();

        NotificationChannel unavailable = stubChannel("offline_ch", true, false, new ArrayList<>());
        NotificationChannel throwingAvail = new NotificationChannel() {
            @Override public String id() { return "broken_avail"; }
            @Override public Component displayName() { return Component.text("Broken"); }
            @Override public boolean isAvailable() { throw new RuntimeException("boom"); }
            @Override public void send(UUID p, MailNotification n) {}
        };
        List<String> goodReceived = new ArrayList<>();
        NotificationChannel good = stubChannel("good", true, true, goodReceived);

        var service = newService(
                () -> cfg, () -> msg, () -> List.of(unavailable, throwingAvail, good), store);

        // Temporarily unavailable registered channel can still be disabled
        assertTrue(service.disableChannel(player, "offline_ch").join());
        assertEquals(Boolean.FALSE, store.get(player, "offline_ch"));

        // Throwing isAvailable() on one channel does not block delivery to subsequent channels
        service.notifyNewMail(player, 2);
        assertEquals(1, goodReceived.size());

        // Failed preference load must NOT fall back to defaults (preserves opt-outs)
        NotificationService.PreferenceStore failingStore = new NotificationService.PreferenceStore() {
            @Override public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                return CompletableFuture.failedFuture(new RuntimeException("DB down"));
            }
            @Override public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                return CompletableFuture.completedFuture(null);
            }
        };
        goodReceived.clear();
        var failingService = newService(() -> cfg, () -> msg, () -> List.of(good), failingStore);
        failingService.notifyNewMail(player, 1);
        assertTrue(goodReceived.isEmpty());
    }

    @Test
    void chatNotificationChannelSendsMessageSoundAndHelp() {
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();
        Audience audience = Mockito.mock(Audience.class);

        var chat = new ChatNotificationChannel(
                () -> msg,
                id -> id.equals(player) ? Optional.of(audience) : Optional.empty(),
                (_, r) -> r.run(),
                (_, tpl, count) -> Component.text(tpl + ":" + count),
                (_, tpl, cmd) -> Component.text(tpl + ":" + cmd));

        chat.send(player, new MailNotification(NotificationKind.NEW_MAIL, 3, false));

        verify(audience, times(2)).sendMessage(any(Component.class));
        verify(audience, times(1)).playSound(any(Sound.class));
    }


    @Test
    void dispatchSkipsChannelDisabledWhilePreferencesWereLoading() {
        Config cfg = new Config();
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();

        CompletableFuture<Map<String, Boolean>> prefFuture = new CompletableFuture<>();
        NotificationService.PreferenceStore delayedReadStore = new NotificationService.PreferenceStore() {
            @Override
            public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                return prefFuture;
            }

            @Override
            public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                return CompletableFuture.completedFuture(null);
            }
        };

        List<String> chatSent = new ArrayList<>();
        List<String> toastSent = new ArrayList<>();
        NotificationChannel chat = stubChannel("chat", true, true, chatSent);
        NotificationChannel toast = stubChannel("toast", true, true, toastSent);

        var service = newService(() -> cfg, () -> msg, () -> List.of(chat, toast), delayedReadStore);

        // Start dispatch while preference load is still in flight
        service.notifyNewMail(player, 1);

        // Player disables chat before preference load completes
        assertTrue(service.disableChannel(player, "chat").join());

        // Stale preference snapshot returns chat=true, toast=true
        prefFuture.complete(Map.of("chat", true, "toast", true));

        assertTrue(chatSent.isEmpty(), "Chat disabled mid-dispatch must not deliver using stale preference");
        assertEquals(1, toastSent.size(), "Unaffected channel must still deliver");
    }

    @Test
    void disableHookCompletesBeforeSubsequentActivationRuns() {
        Config cfg = new Config();
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();

        CompletableFuture<Void> disableWriteGate = new CompletableFuture<>();
        List<String> events = Collections.synchronizedList(new ArrayList<>());

        NotificationService.PreferenceStore gatedStore = new NotificationService.PreferenceStore() {
            @Override
            public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                return CompletableFuture.completedFuture(Map.of());
            }

            @Override
            public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                if (!enabled) {
                    return disableWriteGate.thenRun(() -> events.add("write_false"));
                }
                events.add("write_true");
                return CompletableFuture.completedFuture(null);
            }
        };

        NotificationChannel toast = new NotificationChannel() {
            @Override public String id() { return "toast"; }
            @Override public Component displayName() { return Component.text("Toast"); }
            @Override public boolean isAvailable() { return true; }
            @Override public void send(UUID p, MailNotification n) {}
            @Override public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                events.add("request_enable");
                return CompletableFuture.completedFuture(ActivationResult.activated());
            }
            @Override public void onDisableForPlayer(UUID p) { events.add("disable_hook"); }
        };

        var service = newService(() -> cfg, () -> msg, () -> List.of(toast), gatedStore);

        CompletableFuture<Boolean> disableFuture = service.disableChannel(player, "toast");
        CompletableFuture<NotificationChannel.ActivationResult> enableFuture =
                service.requestEnableChannel(player, "toast", null);

        disableWriteGate.complete(null);
        assertTrue(disableFuture.join());
        assertEquals(NotificationChannel.ActivationResult.Status.ACTIVATED, enableFuture.join().status());

        assertEquals(List.of("write_false", "disable_hook", "request_enable", "write_true"), events);
    }

    @Test
    void canonicalizesWhitespaceChannelIdsAgainstServerConfigAndPreferences() {
        Config cfg = new Config();
        cfg.notification.channels.put("toast", new Config.ChannelConfig(false));
        cfg.notification.channels.put("chat", new Config.ChannelConfig(true));
        Messages msg = new Messages();
        InMemoryPreferenceStore store = new InMemoryPreferenceStore();
        UUID player = UUID.randomUUID();

        List<String> toastSent = new ArrayList<>();
        List<String> chatSent = new ArrayList<>();
        NotificationChannel paddedToast = stubChannel("  Toast  ", true, true, toastSent);
        NotificationChannel paddedChat = stubChannel("  Chat  ", true, true, chatSent);

        var service = newService(() -> cfg, () -> msg, () -> List.of(paddedToast, paddedChat), store);

        // Server-disabled toast must be blocked even when channel.id() has surrounding whitespace/casing
        assertFalse(service.isEffectivelyEnabled(paddedToast, cfg, Map.of()));
        assertEquals(NotificationChannel.ActivationResult.Status.DENIED,
                service.requestEnableChannel(player, "toast", null).join().status());
        assertEquals(1, service.listChannelStatuses(player).join().size());

        // Stored lowercase preference matches padded channel.id()
        store.setPreference(player, "chat", false).join();
        assertFalse(service.isEffectivelyEnabled(paddedChat, cfg, store.getPreferences(player).join()));

        service.notifyNewMail(player, 1);
        assertTrue(toastSent.isEmpty());
        assertTrue(chatSent.isEmpty());
    }

    @Test
    void toggleChannelSerializesConcurrentToggles() {
        Config cfg = new Config();
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();

        CompletableFuture<Void> firstWriteGate = new CompletableFuture<>();
        Map<String, Boolean> persisted = new ConcurrentHashMap<>();
        persisted.put("chat", false);

        NotificationService.PreferenceStore gatedStore = new NotificationService.PreferenceStore() {
            @Override
            public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                return CompletableFuture.completedFuture(Map.copyOf(persisted));
            }

            @Override
            public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                if (enabled) {
                    return firstWriteGate.thenRun(() -> persisted.put(channelId, true));
                }
                persisted.put(channelId, false);
                return CompletableFuture.completedFuture(null);
            }
        };

        NotificationChannel chat = stubChannel("chat", false, true, new ArrayList<>());
        var service = newService(() -> cfg, () -> msg, () -> List.of(chat), gatedStore);

        // Two rapid toggles while initial state is false: first enables, second must see true and disable
        CompletableFuture<NotificationService.ToggleResult> t1 = service.toggleChannel(player, "chat", null);
        CompletableFuture<NotificationService.ToggleResult> t2 = service.toggleChannel(player, "chat", null);

        firstWriteGate.complete(null);
        NotificationService.ToggleResult r1 = t1.join();
        NotificationService.ToggleResult r2 = t2.join();

        assertTrue(r1.found());
        assertFalse(r1.disabled());
        assertNotNull(r1.activationResult());
        assertEquals(NotificationChannel.ActivationResult.Status.ACTIVATED, r1.activationResult().status());

        assertTrue(r2.found());
        assertTrue(r2.disabled());
        assertEquals(Boolean.FALSE, persisted.get("chat"));
    }


    @Test
    void dispatchDoesNotAllocateMutationStatesAndRejectsStaleReadStartedDuringInFlightDisable() {
        Config cfg = new Config();
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();

        CompletableFuture<Void> disableWriteGate = new CompletableFuture<>();
        CompletableFuture<Map<String, Boolean>> dispatchReadGate = new CompletableFuture<>();

        UUID passivePlayer = UUID.randomUUID();
        NotificationService.PreferenceStore gatedStore = new NotificationService.PreferenceStore() {
            @Override
            public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                if (playerId.equals(passivePlayer)) {
                    return CompletableFuture.completedFuture(Map.of());
                }
                return dispatchReadGate;
            }

            @Override
            public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                return disableWriteGate;
            }
        };

        List<String> sent = new ArrayList<>();
        NotificationChannel chat = stubChannel("chat", true, true, sent);
        var service = newService(() -> cfg, () -> msg, () -> List.of(chat), gatedStore);

        // Plain dispatch must not allocate ChannelMutationState entries
        service.notifyNewMail(passivePlayer, 1);
        assertEquals(0, service.trackedMutationStateCount());
        sent.clear();

        // Start disable (write is gated in-flight)
        CompletableFuture<Boolean> disableFuture = service.disableChannel(player, "chat");

        // Dispatch begins while disable is in flight and reads stale true
        service.notifyNewMail(player, 1);

        // Disable finishes write + hook, then stale read completes with true
        disableWriteGate.complete(null);
        assertTrue(disableFuture.join());
        dispatchReadGate.complete(Map.of("chat", true));

        assertTrue(sent.isEmpty(), "Stale preference read started during in-flight disable must not deliver");
    }

    @Test
    void toggleChannelWithPendingExternalFlowDoesNotBlockOrDeadlockDisable() {
        Config cfg = new Config();
        Messages msg = new Messages();
        InMemoryPreferenceStore store = new InMemoryPreferenceStore();
        UUID player = UUID.randomUUID();

        CompletableFuture<NotificationChannel.ActivationResult> externalFlow = new CompletableFuture<>();
        NotificationChannel discord = new NotificationChannel() {
            @Override public String id() { return "discord"; }
            @Override public Component displayName() { return Component.text("Discord"); }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean defaultEnabled() { return false; }
            @Override public void send(UUID p, MailNotification n) {}
            @Override public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                // External flow waits on completeActivation() — would deadlock if queue were held open
                return externalFlow.thenCompose(_ -> context.completeActivation()
                        .thenApply(applied -> applied ? ActivationResult.activated() : ActivationResult.denied(null)));
            }
        };

        var service = newService(() -> cfg, () -> msg, () -> List.of(discord), store);

        CompletableFuture<NotificationService.ToggleResult> toggleFuture =
                service.toggleChannel(player, "discord", null);

        // Subsequent disable while external flow is pending must complete immediately without blocking
        assertTrue(service.disableChannel(player, "discord").join());
        assertEquals(Boolean.FALSE, store.get(player, "discord"));

        // Completing the external flow must see invalidated generation and not overwrite false
        externalFlow.complete(NotificationChannel.ActivationResult.activated());
        NotificationService.ToggleResult toggleResult = toggleFuture.join();
        assertNotNull(toggleResult.activationResult());
        assertEquals(NotificationChannel.ActivationResult.Status.DENIED, toggleResult.activationResult().status());
        assertEquals(Boolean.FALSE, store.get(player, "discord"));
    }

    @Test
    void disableAcceptedDuringTogglePreferenceReadInvalidatesPendingToggleActivation() {
        Config cfg = new Config();
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();

        CompletableFuture<Map<String, Boolean>> readGate = new CompletableFuture<>();
        Map<String, Boolean> persisted = new ConcurrentHashMap<>();
        AtomicReference<NotificationChannel.ActivationContext> capturedCtx = new AtomicReference<>();

        NotificationService.PreferenceStore gatedStore = new NotificationService.PreferenceStore() {
            @Override
            public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                return readGate;
            }

            @Override
            public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                persisted.put(channelId, enabled);
                return CompletableFuture.completedFuture(null);
            }
        };

        NotificationChannel discord = new NotificationChannel() {
            @Override public String id() { return "discord"; }
            @Override public Component displayName() { return Component.text("Discord"); }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean defaultEnabled() { return false; }
            @Override public void send(UUID p, MailNotification n) {}
            @Override public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                capturedCtx.set(context);
                return CompletableFuture.completedFuture(ActivationResult.pending(null));
            }
        };

        var service = newService(() -> cfg, () -> msg, () -> List.of(discord), gatedStore);

        // Start toggle while preference read is gated
        CompletableFuture<NotificationService.ToggleResult> toggleFuture =
                service.toggleChannel(player, "discord", null);

        // Disable is accepted before toggle's preference read completes
        CompletableFuture<Boolean> disableFuture = service.disableChannel(player, "discord");

        // Now preference read finishes with false
        readGate.complete(Map.of("discord", false));

        NotificationService.ToggleResult toggleResult = toggleFuture.join();
        assertTrue(disableFuture.join());
        assertTrue(toggleResult.superseded());
        assertFalse(toggleResult.disabled());
        assertNull(capturedCtx.get(), "Invalidated toggle must not even start pending flow");
        assertEquals(Boolean.FALSE, persisted.get("discord"));
    }


    @Test
    void completeActivationFollowedByActivatedStatusPersistsPreferenceOnlyOnce() {
        Config cfg = new Config();
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();

        AtomicInteger saveTrueCount = new AtomicInteger();
        NotificationService.PreferenceStore countingStore = new NotificationService.PreferenceStore() {
            @Override
            public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                return CompletableFuture.completedFuture(Map.of("discord", false));
            }

            @Override
            public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                if (enabled) {
                    saveTrueCount.incrementAndGet();
                }
                return CompletableFuture.completedFuture(null);
            }
        };

        NotificationChannel discord = new NotificationChannel() {
            @Override public String id() { return "discord"; }
            @Override public Component displayName() { return Component.text("Discord"); }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean defaultEnabled() { return false; }
            @Override public void send(UUID p, MailNotification n) {}
            @Override public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                return context.completeActivation()
                        .thenApply(applied -> applied ? ActivationResult.activated() : ActivationResult.denied(null));
            }
        };

        var service = newService(() -> cfg, () -> msg, () -> List.of(discord), countingStore);

        assertEquals(NotificationChannel.ActivationResult.Status.ACTIVATED,
                service.requestEnableChannel(player, "discord", null).join().status());
        assertEquals(1, saveTrueCount.get(), "requestEnableChannel must not double-save preference");

        saveTrueCount.set(0);
        NotificationService.ToggleResult toggleResult = service.toggleChannel(player, "discord", null).join();
        assertNotNull(toggleResult.activationResult());
        assertEquals(NotificationChannel.ActivationResult.Status.ACTIVATED, toggleResult.activationResult().status());
        assertEquals(1, saveTrueCount.get(), "toggleChannel must not double-save preference");
    }

    @Test
    void dispatchUsesLatestConfigAfterAsyncPreferenceReadCompletes() {
        Config initialCfg = new Config();
        AtomicReference<Config> currentCfg = new AtomicReference<>(initialCfg);
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();

        CompletableFuture<Map<String, Boolean>> readGate = new CompletableFuture<>();
        NotificationService.PreferenceStore gatedStore = new NotificationService.PreferenceStore() {
            @Override
            public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                return readGate;
            }

            @Override
            public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                return CompletableFuture.completedFuture(null);
            }
        };

        List<String> sent = new ArrayList<>();
        NotificationChannel chat = stubChannel("chat", true, true, sent);
        var service = newService(currentCfg::get, () -> msg, () -> List.of(chat), gatedStore);

        // Start dispatch while chat is enabled in server config
        service.notifyNewMail(player, 1);

        // Admin reloads config with chat disabled before preference read completes
        Config reloadedCfg = new Config();
        reloadedCfg.notification.channel("chat").enabled = false;
        currentCfg.set(reloadedCfg);

        readGate.complete(Map.of("chat", true));
        assertTrue(sent.isEmpty(), "Dispatch must re-read latest server config after async preference load");
    }

    @Test
    void toggleDisableBlocksStaleDispatchReadStartedWhileDisableIsInFlight() {
        Config cfg = new Config();
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();

        CompletableFuture<Void> disableWriteGate = new CompletableFuture<>();
        CompletableFuture<Map<String, Boolean>> dispatchReadGate = new CompletableFuture<>();
        AtomicInteger readCount = new AtomicInteger();

        NotificationService.PreferenceStore gatedStore = new NotificationService.PreferenceStore() {
            @Override
            public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                if (readCount.getAndIncrement() == 0) {
                    // First read is for toggleChannel (currently enabled -> will disable)
                    return CompletableFuture.completedFuture(Map.of("chat", true));
                }
                // Second read is for dispatch (gated stale read)
                return dispatchReadGate;
            }

            @Override
            public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                return disableWriteGate;
            }
        };

        List<String> sent = new ArrayList<>();
        NotificationChannel chat = stubChannel("chat", true, true, sent);
        var service = newService(() -> cfg, () -> msg, () -> List.of(chat), gatedStore);

        // Toggle triggers disable (write is gated in-flight)
        CompletableFuture<NotificationService.ToggleResult> toggleFuture =
                service.toggleChannel(player, "chat", null);

        // Dispatch begins while toggle-disable is in flight
        service.notifyNewMail(player, 1);

        // Finish toggle-disable, then stale read completes with true
        disableWriteGate.complete(null);
        assertTrue(toggleFuture.join().disabled());
        dispatchReadGate.complete(Map.of("chat", true));

        assertTrue(sent.isEmpty(), "Stale preference read started during toggle-disable must not deliver");
    }

    @Test
    void requestEnableChannelReChecksServerConfigAfterWaitingOnInFlightDisable() {
        Config initialCfg = new Config();
        AtomicReference<Config> currentCfg = new AtomicReference<>(initialCfg);
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();

        CompletableFuture<Void> disableWriteGate = new CompletableFuture<>();
        NotificationService.PreferenceStore gatedStore = new NotificationService.PreferenceStore() {
            @Override
            public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                return CompletableFuture.completedFuture(Map.of());
            }

            @Override
            public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                return disableWriteGate;
            }
        };

        AtomicInteger requestEnableCalls = new AtomicInteger();
        NotificationChannel discord = new NotificationChannel() {
            @Override public String id() { return "discord"; }
            @Override public Component displayName() { return Component.text("Discord"); }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean defaultEnabled() { return false; }
            @Override public void send(UUID p, MailNotification n) {}
            @Override public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                requestEnableCalls.incrementAndGet();
                return CompletableFuture.completedFuture(ActivationResult.activated());
            }
        };

        var service = newService(currentCfg::get, () -> msg, () -> List.of(discord), gatedStore);

        // Start in-flight disable so requestEnableChannel waits on barrier
        CompletableFuture<Boolean> disableFuture = service.disableChannel(player, "discord");
        CompletableFuture<NotificationChannel.ActivationResult> enableFuture =
                service.requestEnableChannel(player, "discord", null);

        // Admin disables channel in config before barrier releases
        Config reloadedCfg = new Config();
        reloadedCfg.notification.channels.put("discord", new Config.ChannelConfig(false));
        currentCfg.set(reloadedCfg);

        disableWriteGate.complete(null);
        assertTrue(disableFuture.join());
        assertEquals(NotificationChannel.ActivationResult.Status.DENIED, enableFuture.join().status());
        assertEquals(0, requestEnableCalls.get(),
                "requestEnable must not be invoked if channel was disabled while waiting on barrier");
    }

    @Test
    void synchronousCompleteActivationInsideToggleIsNotOvertakenBySubsequentDisable() {
        Config cfg = new Config();
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();

        CompletableFuture<Void> enableWriteGate = new CompletableFuture<>();
        List<String> writeOrder = Collections.synchronizedList(new ArrayList<>());
        Map<String, Boolean> persisted = new ConcurrentHashMap<>();
        persisted.put("discord", false);

        NotificationService.PreferenceStore gatedStore = new NotificationService.PreferenceStore() {
            @Override
            public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                return CompletableFuture.completedFuture(Map.copyOf(persisted));
            }

            @Override
            public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                if (enabled) {
                    return enableWriteGate.thenRun(() -> {
                        writeOrder.add("enable");
                        persisted.put(channelId, true);
                    });
                }
                writeOrder.add("disable");
                persisted.put(channelId, false);
                return CompletableFuture.completedFuture(null);
            }
        };

        NotificationChannel discord = new NotificationChannel() {
            @Override public String id() { return "discord"; }
            @Override public Component displayName() { return Component.text("Discord"); }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean defaultEnabled() { return false; }
            @Override public void send(UUID p, MailNotification n) {}
            @Override public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                // Synchronously invoke completeActivation() while still inside enqueueSerialized's task
                context.completeActivation();
                return CompletableFuture.completedFuture(ActivationResult.pending(null));
            }
        };

        var service = newService(() -> cfg, () -> msg, () -> List.of(discord), gatedStore);

        CompletableFuture<NotificationService.ToggleResult> toggleFuture =
                service.toggleChannel(player, "discord", null);
        // Enqueue disable immediately after synchronous completeActivation() queued its gated write
        CompletableFuture<Boolean> disableFuture = service.disableChannel(player, "discord");

        // Disable must wait behind the gated enable write
        assertFalse(disableFuture.isDone(), "Disable must not overtake queued synchronous activation write");

        enableWriteGate.complete(null);
        assertTrue(disableFuture.join());
        assertNotNull(toggleFuture.join().activationResult());
        assertEquals(List.of("enable", "disable"), writeOrder);
        assertEquals(Boolean.FALSE, persisted.get("discord"));
    }


    @Test
    void deniesDeliveryListingAndEnablingForChannelWithoutPermissionWhileAllowingDisable() {
        Config cfg = new Config();
        Messages msg = new Messages();
        InMemoryPreferenceStore store = new InMemoryPreferenceStore();
        UUID player = UUID.randomUUID();
        TestPermissions perms = new TestPermissions();

        // Revoke only toast permission while keeping mailbox.notification.channel.* = TRUE
        perms.set(player, "mailbox.notification.channel.toast", TriState.FALSE);

        List<String> toastSent = new ArrayList<>();
        List<String> chatSent = new ArrayList<>();
        AtomicBoolean toastDisabledHookCalled = new AtomicBoolean(false);
        NotificationChannel toast = new NotificationChannel() {
            @Override public String id() { return "toast"; }
            @Override public Component displayName() { return Component.text("Toast"); }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean defaultEnabled() { return true; }
            @Override public void send(UUID p, MailNotification n) { toastSent.add("toast"); }
            @Override public void onDisableForPlayer(UUID p) { toastDisabledHookCalled.set(true); }
        };
        NotificationChannel chat = stubChannel("chat", true, true, chatSent);

        var service = newService(() -> cfg, () -> msg, () -> List.of(toast, chat), store, perms);

        // Listing excludes toast
        List<NotificationService.ChannelStatus> statuses = service.listChannelStatuses(player).join();
        assertEquals(List.of("chat"), statuses.stream().map(st -> st.channel().id()).toList());

        // Dispatch skips toast and delivers chat
        service.notifyNewMail(player, 1);
        assertTrue(toastSent.isEmpty());
        assertEquals(List.of("chat"), chatSent);

        // Requesting enable on denied channel returns DENIED
        assertEquals(NotificationChannel.ActivationResult.Status.DENIED,
                service.requestEnableChannel(player, "toast", null).join().status());

        // Toggling a channel whose effective state is false (defaultEnabled=false) when denied returns DENIED
        NotificationChannel optInDenied = stubChannel("discord", false, true, new ArrayList<>());
        perms.set(player, "mailbox.notification.channel.discord", TriState.FALSE);
        var optInService = newService(() -> cfg, () -> msg, () -> List.of(optInDenied), store, perms);
        NotificationService.ToggleResult toggleDenied = optInService.toggleChannel(player, "discord", null).join();
        assertNotNull(toggleDenied.activationResult());
        assertEquals(NotificationChannel.ActivationResult.Status.DENIED, toggleDenied.activationResult().status());

        // Disabling a permission-revoked channel still succeeds so opt-outs/cleanup work
        assertTrue(service.disableChannel(player, "toast").join());
        assertTrue(toastDisabledHookCalled.get());
        assertEquals(Boolean.FALSE, store.get(player, "toast"));
    }

    @Test
    void requestEnableChannelReChecksPermissionAfterWaitingOnBarrier() {
        Config cfg = new Config();
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();

        CompletableFuture<Void> disableWriteGate = new CompletableFuture<>();
        NotificationService.PreferenceStore gatedStore = new NotificationService.PreferenceStore() {
            @Override
            public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                return CompletableFuture.completedFuture(Map.of());
            }

            @Override
            public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                return disableWriteGate;
            }
        };

        AtomicInteger requestEnableCalls = new AtomicInteger();
        NotificationChannel discord = new NotificationChannel() {
            @Override public String id() { return "discord"; }
            @Override public Component displayName() { return Component.text("Discord"); }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean defaultEnabled() { return false; }
            @Override public void send(UUID p, MailNotification n) {}
            @Override public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                requestEnableCalls.incrementAndGet();
                return CompletableFuture.completedFuture(ActivationResult.activated());
            }
        };

        TestPermissions perms = new TestPermissions();
        var service = newService(() -> cfg, () -> msg, () -> List.of(discord), gatedStore, perms);

        CompletableFuture<Boolean> disableFuture = service.disableChannel(player, "discord");
        CompletableFuture<NotificationChannel.ActivationResult> enableFuture =
                service.requestEnableChannel(player, "discord", null);

        // Permission is revoked while waiting on barrier
        perms.set(player, "mailbox.notification.channel.discord", TriState.FALSE);
        disableWriteGate.complete(null);

        assertTrue(disableFuture.join());
        assertEquals(NotificationChannel.ActivationResult.Status.DENIED, enableFuture.join().status());
        assertEquals(0, requestEnableCalls.get());
    }


    @Test
    void toggleCompleteActivationFollowedImmediatelyByActivatedDoesNotDeadlockQueue() {
        Config cfg = new Config();
        Messages msg = new Messages();
        InMemoryPreferenceStore store = new InMemoryPreferenceStore();
        UUID player = UUID.randomUUID();

        NotificationChannel discord = new NotificationChannel() {
            @Override public String id() { return "discord"; }
            @Override public Component displayName() { return Component.text("Discord"); }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean defaultEnabled() { return false; }
            @Override public void send(UUID p, MailNotification n) {}
            @Override public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                // Calls completeActivation() synchronously and immediately returns ACTIVATED
                context.completeActivation();
                return CompletableFuture.completedFuture(ActivationResult.activated());
            }
        };

        var service = newService(() -> cfg, () -> msg, () -> List.of(discord), store);

        NotificationService.ToggleResult toggleResult = service.toggleChannel(player, "discord", null).join();
        assertNotNull(toggleResult.activationResult());
        assertEquals(NotificationChannel.ActivationResult.Status.ACTIVATED, toggleResult.activationResult().status());
        assertEquals(Boolean.TRUE, store.get(player, "discord"));

        // Subsequent disable must also complete cleanly without hanging
        assertTrue(service.disableChannel(player, "discord").join());
        assertEquals(Boolean.FALSE, store.get(player, "discord"));
    }

    @Test
    void disableBetweenCompleteActivationAndExternalActivatedReturnReturnsDeniedWithoutExtraWrite() {
        Config cfg = new Config();
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();

        AtomicInteger saveTrueCount = new AtomicInteger();
        Map<String, Boolean> persisted = new ConcurrentHashMap<>();
        NotificationService.PreferenceStore countingStore = new NotificationService.PreferenceStore() {
            @Override
            public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                return CompletableFuture.completedFuture(Map.copyOf(persisted));
            }

            @Override
            public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                if (enabled) {
                    saveTrueCount.incrementAndGet();
                }
                persisted.put(channelId, enabled);
                return CompletableFuture.completedFuture(null);
            }
        };

        CompletableFuture<NotificationChannel.ActivationResult> externalFlow = new CompletableFuture<>();
        AtomicReference<NotificationChannel.ActivationContext> ctxRef = new AtomicReference<>();
        NotificationChannel discord = new NotificationChannel() {
            @Override public String id() { return "discord"; }
            @Override public Component displayName() { return Component.text("Discord"); }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean defaultEnabled() { return false; }
            @Override public void send(UUID p, MailNotification n) {}
            @Override public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                ctxRef.set(context);
                return externalFlow;
            }
        };

        var service = newService(() -> cfg, () -> msg, () -> List.of(discord), countingStore);

        CompletableFuture<NotificationService.ToggleResult> toggleFuture =
                service.toggleChannel(player, "discord", null);

        // External flow calls completeActivation() first (persists true once)
        assertTrue(ctxRef.get().completeActivation().join());
        assertEquals(1, saveTrueCount.get());

        // Player disables before external flow finishes returning ACTIVATED
        assertTrue(service.disableChannel(player, "discord").join());
        assertEquals(Boolean.FALSE, persisted.get("discord"));

        // Now external flow completes with ACTIVATED
        externalFlow.complete(NotificationChannel.ActivationResult.activated());
        NotificationService.ToggleResult result = toggleFuture.join();
        assertNotNull(result.activationResult());
        assertEquals(NotificationChannel.ActivationResult.Status.DENIED, result.activationResult().status());
        assertEquals(1, saveTrueCount.get(), "Must not issue an extra save after disable");
        assertEquals(Boolean.FALSE, persisted.get("discord"));
    }

    @Test
    void toggleEnabledChannelSupersededByExplicitDisableReturnsSupersededWithoutReportingDisabledSuccess() {
        Config cfg = new Config();
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();

        CompletableFuture<Map<String, Boolean>> readGate = new CompletableFuture<>();
        CompletableFuture<Void> disableWriteGate = new CompletableFuture<>();
        NotificationService.PreferenceStore gatedStore = new NotificationService.PreferenceStore() {
            @Override
            public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                return readGate;
            }

            @Override
            public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                return disableWriteGate;
            }
        };

        NotificationChannel chat = stubChannel("chat", true, true, new ArrayList<>());
        var service = newService(() -> cfg, () -> msg, () -> List.of(chat), gatedStore);

        CompletableFuture<NotificationService.ToggleResult> toggleFuture =
                service.toggleChannel(player, "chat", null);
        CompletableFuture<Boolean> disableFuture = service.disableChannel(player, "chat");

        readGate.complete(Map.of("chat", true));
        NotificationService.ToggleResult toggleResult = toggleFuture.join();
        assertTrue(toggleResult.superseded());
        assertFalse(toggleResult.disabled(), "Superseded toggle must not report disabled success before explicit disable completes");

        disableWriteGate.completeExceptionally(new RuntimeException("db error"));
        assertTrue(disableFuture.isCompletedExceptionally() || disableFuture.handle((_, e) -> e != null).join());
    }

    @Test
    void synchronousExceptionFromToggleDisableSaveReleasesInFlightDisableFlag() {
        Config cfg = new Config();
        Messages msg = new Messages();
        UUID player = UUID.randomUUID();

        AtomicBoolean throwOnWrite = new AtomicBoolean(true);
        NotificationService.PreferenceStore flakyStore = new NotificationService.PreferenceStore() {
            @Override
            public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                return CompletableFuture.completedFuture(Map.of("chat", true));
            }

            @Override
            public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                if (throwOnWrite.get()) {
                    throw new IllegalStateException("executor rejected");
                }
                return CompletableFuture.completedFuture(null);
            }
        };

        List<String> sent = new ArrayList<>();
        NotificationChannel chat = stubChannel("chat", true, true, sent);
        var service = newService(() -> cfg, () -> msg, () -> List.of(chat), flakyStore);

        CompletableFuture<NotificationService.ToggleResult> failedToggle =
                service.toggleChannel(player, "chat", null);
        assertTrue(failedToggle.handle((_, e) -> e != null).join());

        // Because activeDisables was released despite the synchronous throw, subsequent dispatch works
        throwOnWrite.set(false);
        service.notifyNewMail(player, 1);
        assertEquals(List.of("chat"), sent);
    }

    @Test
    void revokingPermissionWhilePendingOrDelayedActivationPreventsPersistingTrue() {
        Config cfg = new Config();
        Messages msg = new Messages();
        InMemoryPreferenceStore store = new InMemoryPreferenceStore();
        UUID player = UUID.randomUUID();

        AtomicReference<NotificationChannel.ActivationContext> pendingCtx = new AtomicReference<>();
        NotificationChannel discord = new NotificationChannel() {
            @Override public String id() { return "discord"; }
            @Override public Component displayName() { return Component.text("Discord"); }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean defaultEnabled() { return false; }
            @Override public void send(UUID p, MailNotification n) {}
            @Override public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                pendingCtx.set(context);
                return CompletableFuture.completedFuture(ActivationResult.pending(null));
            }
        };

        CompletableFuture<NotificationChannel.ActivationResult> delayedFlow = new CompletableFuture<>();
        NotificationChannel delayed = new NotificationChannel() {
            @Override public String id() { return "delayed"; }
            @Override public Component displayName() { return Component.text("Delayed"); }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean defaultEnabled() { return false; }
            @Override public void send(UUID p, MailNotification n) {}
            @Override public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                return delayedFlow;
            }
        };

        TestPermissions perms = new TestPermissions();
        var service = newService(() -> cfg, () -> msg, () -> List.of(discord, delayed), store, perms);

        // 1. External PENDING flow: permission revoked before completeActivation()
        assertEquals(NotificationChannel.ActivationResult.Status.PENDING,
                service.requestEnableChannel(player, "discord", null).join().status());
        perms.set(player, "mailbox.notification.channel.discord", TriState.FALSE);
        assertFalse(pendingCtx.get().completeActivation().join());
        assertNull(store.get(player, "discord"));

        // 2. Delayed ACTIVATED flow: permission revoked before future completes
        CompletableFuture<NotificationChannel.ActivationResult> delayedFuture =
                service.requestEnableChannel(player, "delayed", null);
        perms.set(player, "mailbox.notification.channel.delayed", TriState.FALSE);
        delayedFlow.complete(NotificationChannel.ActivationResult.activated());
        assertEquals(NotificationChannel.ActivationResult.Status.DENIED, delayedFuture.join().status());
        assertNull(store.get(player, "delayed"));
    }

    private static NotificationChannel stubChannel(
            String id, boolean defaultEnabled, boolean available, List<String> deliveries) {
        return new NotificationChannel() {
            @Override
            public String id() { return id; }
            @Override
            public Component displayName() { return Component.text(id); }
            @Override
            public boolean isAvailable() { return available; }
            @Override
            public boolean defaultEnabled() { return defaultEnabled; }
            @Override
            public void send(UUID p, MailNotification n) { deliveries.add(id); }
        };
    }

    @Test
    void staleChannelCompletionCannotPersistPreferenceAfterChannelReplacement() {
        Config cfg = new Config();
        Messages msg = new Messages();
        InMemoryPreferenceStore store = new InMemoryPreferenceStore();
        UUID player = UUID.randomUUID();

        CompletableFuture<NotificationChannel.ActivationResult> flowA = new CompletableFuture<>();
        AtomicReference<NotificationChannel.ActivationContext> capturedCtxA = new AtomicReference<>();

        NotificationChannel implA = new NotificationChannel() {
            @Override public String id() { return "ext"; }
            @Override public Component displayName() { return Component.text("Impl A"); }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean defaultEnabled() { return false; }
            @Override public void send(UUID p, MailNotification n) {}
            @Override public CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
                capturedCtxA.set(context);
                return flowA;
            }
        };
        NotificationChannel implB = stubChannel("ext", false, true, new ArrayList<>());

        AtomicReference<List<NotificationChannel>> activeChannels = new AtomicReference<>(List.of(implA));
        var service = newService(() -> cfg, () -> msg, activeChannels::get, store);

        CompletableFuture<NotificationChannel.ActivationResult> pending =
                service.requestEnableChannel(player, "ext", null);
        assertNotNull(capturedCtxA.get());

        // Replace implA with implB under the same channel ID before implA completes
        activeChannels.set(List.of(implB));

        assertFalse(capturedCtxA.get().completeActivation().join());
        flowA.complete(NotificationChannel.ActivationResult.activated());
        assertEquals(NotificationChannel.ActivationResult.Status.DENIED, pending.join().status());
        assertTrue(store.getPreferences(player).join().isEmpty());
    }
}
