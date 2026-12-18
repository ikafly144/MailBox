package net.sabafly.mailbox.paper.schedule;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.mail.IAttachment;
import net.sabafly.mailbox.paper.mail.MailTemplateImpl;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import net.sabafly.mailbox.paper.mail.PluginMailUser;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.paper.mail.attachments.CommandAttachment;
import net.sabafly.mailbox.paper.notification.NotificationService;
import net.sabafly.mailbox.paper.service.MailServiceImpl;
import net.sabafly.mailbox.paper.storage.StorageMapper;
import net.sabafly.mailbox.paper.utils.EconomyUtils;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.api.storage.AutoSendTemplateHeader;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.UserStore;
import net.sabafly.mailbox.api.storage.DataStoreCapabilities;
import net.sabafly.mailbox.api.storage.NotificationEvent;
import net.sabafly.mailbox.api.storage.NotificationStore;
import net.sabafly.mailbox.api.storage.NotificationSubscription;
import net.sabafly.mailbox.api.storage.StoredMail;
import net.sabafly.mailbox.api.storage.StoredMailTemplate;
import net.sabafly.mailbox.api.storage.TemplateStore;
import net.sabafly.mailbox.api.storage.UserTemplateKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ScheduleManagerTest {

    private record ScheduledEntry(Runnable task, long initialDelay, long period, TimeUnit unit, ScheduledTask handle) {
    }

    private static final class RecordingScheduler implements ScheduleManager.AsyncTaskScheduler {
        final List<ScheduledEntry> entries = new ArrayList<>();

        @Override
        public ScheduledTask scheduleAtFixedRate(Runnable task, long initialDelay, long period, TimeUnit unit) {
            ScheduledTask handle = mock(ScheduledTask.class);
            entries.add(new ScheduledEntry(task, initialDelay, period, unit, handle));
            return handle;
        }
    }

    private static final class FakeSubscription implements NotificationSubscription {
        private final AtomicBoolean active = new AtomicBoolean(true);

        @Override
        public void unsubscribe() {
            active.set(false);
        }

        @Override
        public boolean isActive() {
            return active.get();
        }
    }

    @Test
    void slavePushDataStoreSubscribesWithoutPeriodicTasksAndUnsubscribesOnStop() {
        DataStore store = mock(DataStore.class);
        NotificationStore notificationStore = mock(NotificationStore.class);
        FakeSubscription subscription = new FakeSubscription();
        AtomicReference<Consumer<NotificationEvent>> capturedListener = new AtomicReference<>();

        when(store.id()).thenReturn("slave-push");
        when(store.capabilities()).thenReturn(DataStoreCapabilities.fullProxy());
        when(store.notifications()).thenReturn(notificationStore);
        when(notificationStore.subscribeNotifications(any())).thenAnswer(inv -> {
            capturedListener.set(inv.getArgument(0));
            return subscription;
        });

        RecordingScheduler scheduler = new RecordingScheduler();
        ScheduleManager manager = new ScheduleManager(
                mock(MailBoxPaper.class),
                store,
                StorageMapper.DEFAULT,
                mock(MailServiceImpl.class),
                mock(NotificationService.class),
                _ -> {},
                scheduler,
                _ -> null);

        manager.start();

        assertTrue(manager.isPushSubscriptionActive());
        assertFalse(manager.isPeriodicSchedulingActive());
        assertFalse(manager.isPeriodicTickActive());
        assertFalse(manager.isCodSchedulingActive());
        assertTrue(scheduler.entries.isEmpty());
        assertNotNull(capturedListener.get());

        manager.stop();
        assertFalse(manager.isPushSubscriptionActive());
        assertFalse(subscription.isActive());
    }

    @Test
    void masterPollingDataStoreRunsBothPeriodicTickAndCodExpirationWithoutPush() {
        DataStore store = mock(DataStore.class);
        NotificationStore notificationStore = mock(NotificationStore.class);
        TemplateStore templateStore = mock(TemplateStore.class);

        when(store.id()).thenReturn("master-local");
        when(store.capabilities()).thenReturn(DataStoreCapabilities.fullLocal());
        when(store.notifications()).thenReturn(notificationStore);
        when(store.templates()).thenReturn(Optional.of(templateStore));

        RecordingScheduler scheduler = new RecordingScheduler();
        ScheduleManager manager = new ScheduleManager(
                mock(MailBoxPaper.class),
                store,
                StorageMapper.DEFAULT,
                mock(MailServiceImpl.class),
                mock(NotificationService.class),
                _ -> {},
                scheduler,
                _ -> null);

        manager.start();

        assertFalse(manager.isPushSubscriptionActive());
        assertTrue(manager.isPeriodicSchedulingActive());
        assertTrue(manager.isPeriodicTickActive());
        assertTrue(manager.isCodSchedulingActive());
        assertEquals(2, scheduler.entries.size());
        assertEquals(1L, scheduler.entries.get(0).period());
        assertEquals(10L, scheduler.entries.get(1).period());
        verify(notificationStore, never()).subscribeNotifications(any());

        manager.stop();
        assertFalse(manager.isPeriodicSchedulingActive());
        verify(scheduler.entries.get(0).handle()).cancel();
        verify(scheduler.entries.get(1).handle()).cancel();
    }

    @Test
    void masterPushDataStoreWithoutTemplatesRunsOnlyPushAndCodExpiration() {
        DataStore store = mock(DataStore.class);
        NotificationStore notificationStore = mock(NotificationStore.class);
        FakeSubscription subscription = new FakeSubscription();

        when(store.id()).thenReturn("master-push-no-templates");
        when(store.capabilities()).thenReturn(new DataStoreCapabilities(true, true, false, false, true, true, true));
        when(store.notifications()).thenReturn(notificationStore);
        when(store.templates()).thenReturn(Optional.empty());
        when(notificationStore.subscribeNotifications(any())).thenReturn(subscription);

        RecordingScheduler scheduler = new RecordingScheduler();
        ScheduleManager manager = new ScheduleManager(
                mock(MailBoxPaper.class),
                store,
                StorageMapper.DEFAULT,
                mock(MailServiceImpl.class),
                mock(NotificationService.class),
                _ -> {},
                scheduler,
                _ -> null);

        manager.start();

        assertTrue(manager.isPushSubscriptionActive());
        assertFalse(manager.isPeriodicTickActive());
        assertTrue(manager.isCodSchedulingActive());
        assertEquals(1, scheduler.entries.size());
        assertEquals(10L, scheduler.entries.get(0).period());

        manager.stop();
        assertFalse(subscription.isActive());
        verify(scheduler.entries.get(0).handle()).cancel();
    }

    @Test
    void masterPushDataStoreWithTemplatesRunsPushAutoSendTickAndCodExpiration() {
        DataStore store = mock(DataStore.class);
        NotificationStore notificationStore = mock(NotificationStore.class);
        TemplateStore templateStore = mock(TemplateStore.class);
        FakeSubscription subscription = new FakeSubscription();

        when(store.id()).thenReturn("master-push-templates");
        when(store.capabilities()).thenReturn(new DataStoreCapabilities(true, true, true, true, true, true, true));
        when(store.notifications()).thenReturn(notificationStore);
        when(store.templates()).thenReturn(Optional.of(templateStore));
        when(notificationStore.subscribeNotifications(any())).thenReturn(subscription);

        RecordingScheduler scheduler = new RecordingScheduler();
        ScheduleManager manager = new ScheduleManager(
                mock(MailBoxPaper.class),
                store,
                StorageMapper.DEFAULT,
                mock(MailServiceImpl.class),
                mock(NotificationService.class),
                _ -> {},
                scheduler,
                _ -> null);

        manager.start();

        assertTrue(manager.isPushSubscriptionActive());
        assertTrue(manager.isPeriodicTickActive());
        assertTrue(manager.isCodSchedulingActive());
        assertEquals(2, scheduler.entries.size());

        manager.stop();
    }

    @Test
    void slavePollingFallbackRunsPollingTickWithoutCodExpirationOrPush() {
        DataStore store = mock(DataStore.class);
        NotificationStore notificationStore = mock(NotificationStore.class);

        when(store.id()).thenReturn("slave-polling");
        when(store.capabilities()).thenReturn(new DataStoreCapabilities(false, false, true, true, true, false, false));
        when(store.notifications()).thenReturn(notificationStore);
        when(store.templates()).thenReturn(Optional.empty());

        RecordingScheduler scheduler = new RecordingScheduler();
        ScheduleManager manager = new ScheduleManager(
                mock(MailBoxPaper.class),
                store,
                StorageMapper.DEFAULT,
                mock(MailServiceImpl.class),
                mock(NotificationService.class),
                _ -> {},
                scheduler,
                _ -> null);

        manager.start();

        assertFalse(manager.isPushSubscriptionActive());
        assertTrue(manager.isPeriodicTickActive());
        assertFalse(manager.isCodSchedulingActive());
        assertEquals(1, scheduler.entries.size());
        assertEquals(1L, scheduler.entries.get(0).period());
        verify(notificationStore, never()).subscribeNotifications(any());

        manager.stop();
    }

    @Test
    void pushNotificationInvalidatesStatsAndNotifiesOnlinePlayerOnlyForNewMail() throws InterruptedException {
        UUID onlineId = UUID.randomUUID();
        UUID offlineId = UUID.randomUUID();
        Player onlinePlayer = mock(Player.class);

        DataStore store = mock(DataStore.class);
        NotificationStore notificationStore = mock(NotificationStore.class);
        FakeSubscription subscription = new FakeSubscription();
        AtomicReference<Consumer<NotificationEvent>> listenerRef = new AtomicReference<>();

        when(store.id()).thenReturn("slave-push");
        when(store.capabilities()).thenReturn(DataStoreCapabilities.fullProxy());
        when(store.notifications()).thenReturn(notificationStore);
        when(notificationStore.subscribeNotifications(any())).thenAnswer(inv -> {
            listenerRef.set(inv.getArgument(0));
            return subscription;
        });

        List<UUID> invalidated = new ArrayList<>();
        NotificationService notificationService = mock(NotificationService.class);
        Map<UUID, Player> onlinePlayers = Map.of(onlineId, onlinePlayer);

        ScheduleManager manager = new ScheduleManager(
                mock(MailBoxPaper.class),
                store,
                StorageMapper.DEFAULT,
                mock(MailServiceImpl.class),
                notificationService,
                invalidated::add,
                new RecordingScheduler(),
                onlinePlayers::get);
        manager.start();

        Consumer<NotificationEvent> listener = listenerRef.get();
        assertNotNull(listener);

        // Simulate dispatch from an off-server broker thread
        CountDownLatch latch = new CountDownLatch(1);
        Thread brokerThread = new Thread(() -> {
            try {
                listener.accept(NotificationEvent.newMail(onlineId, 2));
                listener.accept(NotificationEvent.newMail(offlineId, 4));
                listener.accept(NotificationEvent.codUpdated(onlineId));
                listener.accept(NotificationEvent.mailUpdated(onlineId));
            } finally {
                latch.countDown();
            }
        }, "test-broker-thread");
        brokerThread.start();
        assertTrue(latch.await(5, TimeUnit.SECONDS));

        assertEquals(List.of(onlineId, offlineId, onlineId, onlineId), invalidated);
        verify(notificationService, times(1)).notifyNewMail(onlinePlayer, 2);
        verifyNoMoreInteractions(notificationService);

        manager.stop();

        // Late-arriving events from a broker thread after stop() are ignored
        listener.accept(NotificationEvent.newMail(onlineId, 5));
        assertEquals(4, invalidated.size());
        verifyNoMoreInteractions(notificationService);
    }

    @Test
    void pushNotificationIsolatesExceptionsAndHandlesInactiveOrFailingSubscribe() {
        UUID onlineId = UUID.randomUUID();
        Player onlinePlayer = mock(Player.class);
        NotificationService notificationService = mock(NotificationService.class);
        doThrow(new RuntimeException("channel failure")).when(notificationService).notifyNewMail(onlinePlayer, 1);

        DataStore failingStore = mock(DataStore.class);
        NotificationStore failingNotifStore = mock(NotificationStore.class);
        when(failingStore.id()).thenReturn("broken-push");
        when(failingStore.capabilities()).thenReturn(DataStoreCapabilities.fullProxy());
        when(failingStore.notifications()).thenReturn(failingNotifStore);
        when(failingNotifStore.subscribeNotifications(any())).thenThrow(new RuntimeException("broker offline"));

        RecordingScheduler failingScheduler = new RecordingScheduler();
        ScheduleManager failingManager = new ScheduleManager(
                mock(MailBoxPaper.class),
                failingStore,
                StorageMapper.DEFAULT,
                mock(MailServiceImpl.class),
                notificationService,
                _ -> {
                    throw new RuntimeException("cache error");
                },
                failingScheduler,
                id -> onlineId.equals(id) ? onlinePlayer : null);

        assertDoesNotThrow(failingManager::start);
        assertFalse(failingManager.isPushSubscriptionActive());
        assertTrue(failingManager.isPeriodicTickActive());
        assertFalse(failingManager.isCodSchedulingActive());
        assertEquals(1, failingScheduler.entries.size());
        assertEquals(1L, failingScheduler.entries.get(0).period());

        // Even if both statsInvalidator and notificationService throw, handlePushNotification does not throw
        assertDoesNotThrow(() -> failingManager.handlePushNotification(NotificationEvent.newMail(onlineId, 1)));
        verify(notificationService).notifyNewMail(onlinePlayer, 1);

        failingManager.stop();

        // Inactive (NOOP) subscription also falls back to polling
        DataStore noopStore = mock(DataStore.class);
        NotificationStore noopNotifStore = mock(NotificationStore.class);
        when(noopStore.id()).thenReturn("noop-push");
        when(noopStore.capabilities()).thenReturn(DataStoreCapabilities.fullProxy());
        when(noopStore.notifications()).thenReturn(noopNotifStore);
        when(noopNotifStore.subscribeNotifications(any())).thenReturn(NotificationSubscription.noop());

        RecordingScheduler noopScheduler = new RecordingScheduler();
        ScheduleManager noopManager = new ScheduleManager(
                mock(MailBoxPaper.class),
                noopStore,
                StorageMapper.DEFAULT,
                mock(MailServiceImpl.class),
                mock(NotificationService.class),
                _ -> {},
                noopScheduler,
                _ -> null);

        noopManager.start();
        assertFalse(noopManager.isPushSubscriptionActive());
        assertTrue(noopManager.isPeriodicTickActive());
        assertFalse(noopManager.isCodSchedulingActive());
        assertEquals(1, noopScheduler.entries.size());
        noopManager.stop();
    }

    @Test
    void pushNotificationSkipsDisabledAndUnregisteredUsers() {
        UUID activeId = UUID.randomUUID();
        UUID disabledId = UUID.randomUUID();
        UUID unregisteredId = UUID.randomUUID();
        Player activePlayer = mock(Player.class);
        Player disabledPlayer = mock(Player.class);
        Player unregisteredPlayer = mock(Player.class);
        NotificationService notificationService = mock(NotificationService.class);

        PlayerUser activeUser = mock(PlayerUser.class);
        when(activeUser.isActive()).thenReturn(true);
        PlayerUser disabledUser = mock(PlayerUser.class);
        when(disabledUser.isActive()).thenReturn(false);

        DataStore store = mock(DataStore.class);
        NotificationStore notifStore = mock(NotificationStore.class);
        UserStore userStore = mock(UserStore.class);
        when(store.id()).thenReturn("push-store");
        when(store.capabilities()).thenReturn(DataStoreCapabilities.fullProxy());
        when(store.notifications()).thenReturn(notifStore);
        when(store.users()).thenReturn(userStore);
        when(notifStore.subscribeNotifications(any())).thenReturn(new NotificationSubscription() {
            @Override
            public boolean isActive() {
                return true;
            }

            @Override
            public void unsubscribe() {
            }
        });
        when(userStore.getUser(activeId)).thenReturn(java.util.concurrent.CompletableFuture.completedFuture(Optional.of(activeUser)));
        when(userStore.getUser(disabledId)).thenReturn(java.util.concurrent.CompletableFuture.completedFuture(Optional.of(disabledUser)));
        when(userStore.getUser(unregisteredId)).thenReturn(java.util.concurrent.CompletableFuture.completedFuture(Optional.empty()));

        Map<UUID, Player> online = Map.of(
                activeId, activePlayer,
                disabledId, disabledPlayer,
                unregisteredId, unregisteredPlayer);
        ScheduleManager manager = new ScheduleManager(
                mock(MailBoxPaper.class),
                store,
                StorageMapper.DEFAULT,
                mock(MailServiceImpl.class),
                notificationService,
                _ -> {},
                new RecordingScheduler(),
                online::get);
        manager.start();

        manager.handlePushNotification(NotificationEvent.newMail(activeId, 2));
        manager.handlePushNotification(NotificationEvent.newMail(disabledId, 3));
        manager.handlePushNotification(NotificationEvent.newMail(unregisteredId, 1));

        verify(notificationService, times(1)).notifyNewMail(activePlayer, 2);
        verifyNoMoreInteractions(notificationService);
        manager.stop();
    }

    private static StorageMapper testMapper(ItemStack dummyIcon) {
        ItemCodec stubCodec = new ItemCodec() {
            @Override
            public byte[] serialize(ItemStack item) {
                return "ITEM".getBytes(StandardCharsets.UTF_8);
            }

            @Override
            public ItemStack deserialize(byte[] bytes) {
                return dummyIcon;
            }

            @Override
            public byte[] fallbackPreviewBytes() {
                return "FALLBACK".getBytes(StandardCharsets.UTF_8);
            }
        };
        return new StorageMapper(stubCodec);
    }

    private static Player mockOnlinePlayer(UUID id, String name) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn(name);
        return player;
    }

    private static PlayerMailUser playerMailUser(UUID id, String name, UserStatus status) {
        OfflinePlayer offline = mock(OfflinePlayer.class);
        when(offline.getUniqueId()).thenReturn(id);
        when(offline.getName()).thenReturn(name);
        return new PlayerMailUser(offline, Key.key("minecraft", MailUser.sanitizeName(name)), status, name);
    }

    @Test
    void idlePeriodicTickUsesLightweightProjectionsWithoutHydratingUsersOrTemplates() {
        UUID activeId = UUID.randomUUID();
        UUID disabledId = UUID.randomUUID();
        UUID templateId = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.of(2026, 6, 1, 12, 0, 0);

        Player activePlayer = mockOnlinePlayer(activeId, "Alice");
        Player disabledPlayer = mockOnlinePlayer(disabledId, "Bob");

        DataStore store = mock(DataStore.class);
        UserStore userStore = mock(UserStore.class);
        NotificationStore notificationStore = mock(NotificationStore.class);
        TemplateStore templateStore = mock(TemplateStore.class);
        NotificationService notificationService = mock(NotificationService.class);

        when(store.users()).thenReturn(userStore);
        when(store.notifications()).thenReturn(notificationStore);
        when(store.templates()).thenReturn(Optional.of(templateStore));

        when(userStore.getActivePlayerUserIds(List.of(activeId, disabledId)))
                .thenReturn(CompletableFuture.completedFuture(Set.of(activeId)));
        when(notificationStore.consumeUnreadNotificationCounts(List.of(activeId)))
                .thenReturn(CompletableFuture.completedFuture(Map.of(activeId, 3)));

        AutoSendTemplateHeader activeHeader = new AutoSendTemplateHeader(
                templateId,
                SystemMailUser.SYSTEM_UUID,
                true,
                now.minusHours(1),
                now.plusHours(1),
                Duration.ofHours(1),
                null,
                0.0,
                false,
                false);
        when(templateStore.getActiveAutoSendTemplateHeaders(now))
                .thenReturn(CompletableFuture.completedFuture(List.of(activeHeader)));
        // Already delivered in the current interval slot (intervalCount = 1)
        when(templateStore.getUserTemplateTimesBatch(List.of(activeId), List.of(templateId)))
                .thenReturn(CompletableFuture.completedFuture(
                        Map.of(new UserTemplateKey(activeId, templateId, 1), now.minusMinutes(10))));

        ScheduleManager manager = new ScheduleManager(
                mock(MailBoxPaper.class),
                store,
                StorageMapper.DEFAULT,
                mock(MailServiceImpl.class),
                notificationService,
                _ -> {},
                new RecordingScheduler(),
                id -> activeId.equals(id) ? activePlayer : (disabledId.equals(id) ? disabledPlayer : null),
                () -> List.of(activePlayer, disabledPlayer),
                (_, r) -> r.run(),
                Runnable::run,
                () -> now);

        manager.runPeriodicTick(true, true);

        verify(userStore, times(1)).getActivePlayerUserIds(List.of(activeId, disabledId));
        verify(notificationStore, times(1)).consumeUnreadNotificationCounts(List.of(activeId));
        verify(notificationService, times(1)).notifyNewMail(activePlayer, 3);
        verify(templateStore, times(1)).getActiveAutoSendTemplateHeaders(now);
        verify(templateStore, times(1)).getUserTemplateTimesBatch(List.of(activeId), List.of(templateId));

        // Zero full user/template hydration on idle tick
        verify(userStore, never()).getUsersByIds(any());
        verify(templateStore, never()).getActiveAutoSendTemplates(any());
        verify(templateStore, never()).getTemplatesByIds(any());
        verify(templateStore, never()).tryDeliverAutoSendMail(any(), any(), anyInt(), any(), any());
    }

    @Test
    void periodicTickReturnsImmediatelyWhenNoOnlinePlayersAreActive() {
        UUID disabledId = UUID.randomUUID();
        Player disabledPlayer = mockOnlinePlayer(disabledId, "Disabled");

        DataStore store = mock(DataStore.class);
        UserStore userStore = mock(UserStore.class);
        NotificationStore notificationStore = mock(NotificationStore.class);
        TemplateStore templateStore = mock(TemplateStore.class);

        when(store.users()).thenReturn(userStore);
        when(store.notifications()).thenReturn(notificationStore);
        when(store.templates()).thenReturn(Optional.of(templateStore));
        when(userStore.getActivePlayerUserIds(List.of(disabledId)))
                .thenReturn(CompletableFuture.completedFuture(Set.of()));

        ScheduleManager manager = new ScheduleManager(
                mock(MailBoxPaper.class),
                store,
                StorageMapper.DEFAULT,
                mock(MailServiceImpl.class),
                mock(NotificationService.class),
                _ -> {},
                new RecordingScheduler(),
                id -> disabledId.equals(id) ? disabledPlayer : null,
                () -> List.of(disabledPlayer),
                (_, r) -> r.run(),
                Runnable::run,
                LocalDateTime::now);

        manager.runPeriodicTick(true, true);

        verify(userStore, times(1)).getActivePlayerUserIds(List.of(disabledId));
        verifyNoInteractions(notificationStore);
        verifyNoInteractions(templateStore);
        verify(userStore, never()).getUsersByIds(any());
    }

    @Test
    void periodicTickHydratesLazilyAndEnforcesPermissionsCodValidityAndDisabledSenderFiltering() {
        UUID vipId = UUID.randomUUID();
        UUID regularId = UUID.randomUUID();
        UUID alreadyDeliveredId = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.of(2026, 6, 1, 12, 0, 0);

        Player vipPlayer = mockOnlinePlayer(vipId, "VipUser");
        when(vipPlayer.permissionValue("mail.vip")).thenReturn(TriState.TRUE);
        Player regularPlayer = mockOnlinePlayer(regularId, "RegularUser");
        when(regularPlayer.permissionValue("mail.vip")).thenReturn(TriState.FALSE);
        Player alreadyDeliveredPlayer = mockOnlinePlayer(alreadyDeliveredId, "DoneUser");

        PlayerMailUser vipMailUser = playerMailUser(vipId, "VipUser", UserStatus.ACTIVE);
        PlayerMailUser regularMailUser = playerMailUser(regularId, "RegularUser", UserStatus.ACTIVE);

        ItemStack dummyIcon = mock(ItemStack.class);
        when(dummyIcon.clone()).thenReturn(dummyIcon);
        StorageMapper mapper = testMapper(dummyIcon);

        UUID vipTemplateId = UUID.randomUUID();
        UUID disabledSenderTemplateId = UUID.randomUUID();
        UUID codNoAttachmentId = UUID.randomUUID();
        UUID codCurrencyAttachmentId = UUID.randomUUID();
        UUID validCodTemplateId = UUID.randomUUID();

        IAttachment<?, ?> cmdAttachment = new CommandAttachment(
                UUID.randomUUID(), "Reward", false, dummyIcon, null, Duration.ofDays(1), "say hi");
        MailTemplateImpl vipTemplate = new MailTemplateImpl(
                vipTemplateId, "VIP Gift", "Hello {player}", List.of(cmdAttachment), true,
                SystemMailUser.SYSTEM_USER, now.minusHours(1), now.plusHours(1),
                Duration.ofHours(1), "mail.vip", 0.0);
        MailTemplateImpl validCodTemplate = new MailTemplateImpl(
                validCodTemplateId, "COD Offer", "Pay up {player}", List.of(cmdAttachment), true,
                SystemMailUser.SYSTEM_USER, now.minusHours(1), now.plusHours(1),
                Duration.ofHours(1), null, 50.0);
        StoredMailTemplate storedVip = mapper.toStoredTemplate(vipTemplate);
        StoredMailTemplate storedValidCod = mapper.toStoredTemplate(validCodTemplate);

        AutoSendTemplateHeader vipHeader = new AutoSendTemplateHeader(
                vipTemplateId, SystemMailUser.SYSTEM_UUID, true,
                now.minusHours(1), now.plusHours(1), Duration.ofHours(1), "mail.vip", 0.0, true, false);
        AutoSendTemplateHeader disabledSenderHeader = new AutoSendTemplateHeader(
                disabledSenderTemplateId, UUID.randomUUID(), false,
                now.minusHours(1), now.plusHours(1), Duration.ofHours(1), null, 0.0, false, false);
        AutoSendTemplateHeader codNoAttachmentHeader = new AutoSendTemplateHeader(
                codNoAttachmentId, SystemMailUser.SYSTEM_UUID, true,
                now.minusHours(1), now.plusHours(1), Duration.ofHours(1), null, 50.0, false, false);
        AutoSendTemplateHeader codCurrencyHeader = new AutoSendTemplateHeader(
                codCurrencyAttachmentId, SystemMailUser.SYSTEM_UUID, true,
                now.minusHours(1), now.plusHours(1), Duration.ofHours(1), null, 50.0, true, true);
        AutoSendTemplateHeader validCodHeader = new AutoSendTemplateHeader(
                validCodTemplateId, SystemMailUser.SYSTEM_UUID, true,
                now.minusHours(1), now.plusHours(1), Duration.ofHours(1), null, 50.0, true, false);

        DataStore store = mock(DataStore.class);
        UserStore userStore = mock(UserStore.class);
        NotificationStore notificationStore = mock(NotificationStore.class);
        TemplateStore templateStore = mock(TemplateStore.class);
        when(store.users()).thenReturn(userStore);
        when(store.notifications()).thenReturn(notificationStore);
        when(store.templates()).thenReturn(Optional.of(templateStore));

        List<UUID> allOnline = List.of(vipId, regularId, alreadyDeliveredId);
        when(userStore.getActivePlayerUserIds(allOnline))
                .thenReturn(CompletableFuture.completedFuture(Set.of(vipId, regularId, alreadyDeliveredId)));
        when(notificationStore.consumeUnreadNotificationCounts(allOnline))
                .thenReturn(CompletableFuture.completedFuture(Map.of()));
        when(templateStore.getActiveAutoSendTemplateHeaders(now))
                .thenReturn(CompletableFuture.completedFuture(List.of(
                        vipHeader, disabledSenderHeader, codNoAttachmentHeader, codCurrencyHeader, validCodHeader)));

        // Only vipTemplateId and validCodTemplateId survive header validation
        when(templateStore.getUserTemplateTimesBatch(allOnline, List.of(vipTemplateId, validCodTemplateId)))
                .thenReturn(CompletableFuture.completedFuture(Map.of(
                        new UserTemplateKey(alreadyDeliveredId, vipTemplateId, 1), now.minusMinutes(5),
                        new UserTemplateKey(alreadyDeliveredId, validCodTemplateId, 1), now.minusMinutes(5))));

        // Only due players (vipId, regularId) and due templates (vipTemplateId, validCodTemplateId) are hydrated
        when(userStore.getUsersByIds(Set.of(vipId, regularId)))
                .thenReturn(CompletableFuture.completedFuture(Map.of(
                        vipId, vipMailUser,
                        regularId, regularMailUser)));
        when(templateStore.getTemplatesByIds(Set.of(vipTemplateId, validCodTemplateId)))
                .thenReturn(CompletableFuture.completedFuture(Map.of(
                        vipTemplateId, storedVip,
                        validCodTemplateId, storedValidCod)));
        when(templateStore.tryDeliverAutoSendMail(any(), any(), anyInt(), any(), any(StoredMail.class)))
                .thenReturn(CompletableFuture.completedFuture(true));

        List<UUID> invalidated = new ArrayList<>();
        Config config = new Config();
        config.cod.enabled = true;

        try (var mockedMailBox = Mockito.mockStatic(MailBoxPaper.class);
                var mockedEconomy = Mockito.mockStatic(EconomyUtils.class)) {
            mockedMailBox.when(MailBoxPaper::config).thenReturn(config);
            mockedMailBox.when(MailBoxPaper::tryConfig).thenReturn(Optional.of(config));
            mockedEconomy.when(EconomyUtils::isAvailable).thenReturn(true);

            ScheduleManager manager = new ScheduleManager(
                    mock(MailBoxPaper.class),
                    store,
                    mapper,
                    mock(MailServiceImpl.class),
                    mock(NotificationService.class),
                    invalidated::add,
                    new RecordingScheduler(),
                    _ -> null,
                    () -> List.of(vipPlayer, regularPlayer, alreadyDeliveredPlayer),
                    (_, r) -> r.run(),
                    Runnable::run,
                    () -> now);

            manager.runPeriodicTick(true, true);
        }

        // Verify lazy hydration requested ONLY due players and valid due templates
        verify(userStore, times(1)).getUsersByIds(Set.of(vipId, regularId));
        verify(templateStore, times(1)).getTemplatesByIds(Set.of(vipTemplateId, validCodTemplateId));
        verify(templateStore, never()).getActiveAutoSendTemplates(any());

        // vipPlayer gets both VIP and COD; regularPlayer gets only COD (permission denied for VIP);
        // alreadyDeliveredPlayer gets none
        verify(templateStore, times(1)).tryDeliverAutoSendMail(
                eq(vipMailUser), eq(vipTemplateId), eq(1), eq(Duration.ofHours(1)), any(StoredMail.class));
        verify(templateStore, times(1)).tryDeliverAutoSendMail(
                eq(vipMailUser), eq(validCodTemplateId), eq(1), eq(Duration.ofHours(1)), any(StoredMail.class));
        verify(templateStore, times(1)).tryDeliverAutoSendMail(
                eq(regularMailUser), eq(validCodTemplateId), eq(1), eq(Duration.ofHours(1)), any(StoredMail.class));
        verify(templateStore, never()).tryDeliverAutoSendMail(
                eq(regularMailUser), eq(vipTemplateId), anyInt(), any(), any(StoredMail.class));
        assertEquals(List.of(vipId, vipId, regularId), invalidated);
    }

    @Test
    void periodicTickSafelySkipsEntriesDisabledOrDeletedBeforeHydration() {
        UUID playerId = UUID.randomUUID();
        UUID deletedTemplateId = UUID.randomUUID();
        UUID disabledSenderTemplateId = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.of(2026, 6, 1, 12, 0, 0);

        Player player = mockOnlinePlayer(playerId, "RacePlayer");
        PlayerMailUser disabledAfterCheck = playerMailUser(playerId, "RacePlayer", UserStatus.DISABLED);

        ItemStack dummyIcon = mock(ItemStack.class);
        when(dummyIcon.clone()).thenReturn(dummyIcon);
        StorageMapper mapper = testMapper(dummyIcon);

        PluginMailUser disabledSender = PluginMailUser.createPlugin(
                UUID.randomUUID(), "ShopBot", "shop", null, null, UserStatus.DISABLED);
        MailTemplateImpl templateWithDisabledSender = new MailTemplateImpl(
                disabledSenderTemplateId, "Offer", "Body", List.of(), true,
                disabledSender, now.minusHours(1), now.plusHours(1), Duration.ofHours(1), null, 0.0);

        AutoSendTemplateHeader deletedHeader = new AutoSendTemplateHeader(
                deletedTemplateId, SystemMailUser.SYSTEM_UUID, true,
                now.minusHours(1), now.plusHours(1), Duration.ofHours(1), null, 0.0, false, false);
        AutoSendTemplateHeader disabledSenderHeader = new AutoSendTemplateHeader(
                disabledSenderTemplateId, disabledSender.id(), true,
                now.minusHours(1), now.plusHours(1), Duration.ofHours(1), null, 0.0, false, false);

        DataStore store = mock(DataStore.class);
        UserStore userStore = mock(UserStore.class);
        TemplateStore templateStore = mock(TemplateStore.class);
        when(store.users()).thenReturn(userStore);
        when(store.templates()).thenReturn(Optional.of(templateStore));

        when(userStore.getActivePlayerUserIds(List.of(playerId)))
                .thenReturn(CompletableFuture.completedFuture(Set.of(playerId)));
        when(templateStore.getActiveAutoSendTemplateHeaders(now))
                .thenReturn(CompletableFuture.completedFuture(List.of(deletedHeader, disabledSenderHeader)));
        when(templateStore.getUserTemplateTimesBatch(List.of(playerId), List.of(deletedTemplateId, disabledSenderTemplateId)))
                .thenReturn(CompletableFuture.completedFuture(Map.of()));
        when(userStore.getUsersByIds(Set.of(playerId)))
                .thenReturn(CompletableFuture.completedFuture(Map.of(playerId, disabledAfterCheck)));
        // deletedTemplateId missing; disabledSenderTemplateId now has a disabled sender
        when(templateStore.getTemplatesByIds(Set.of(deletedTemplateId, disabledSenderTemplateId)))
                .thenReturn(CompletableFuture.completedFuture(
                        Map.of(disabledSenderTemplateId, mapper.toStoredTemplate(templateWithDisabledSender))));

        ScheduleManager manager = new ScheduleManager(
                mock(MailBoxPaper.class),
                store,
                mapper,
                mock(MailServiceImpl.class),
                mock(NotificationService.class),
                _ -> {},
                new RecordingScheduler(),
                _ -> null,
                () -> List.of(player),
                (_, r) -> r.run(),
                Runnable::run,
                () -> now);

        assertDoesNotThrow(() -> manager.runPeriodicTick(false, true));
        verify(templateStore, never()).tryDeliverAutoSendMail(any(), any(), anyInt(), any(), any());
    }
}
