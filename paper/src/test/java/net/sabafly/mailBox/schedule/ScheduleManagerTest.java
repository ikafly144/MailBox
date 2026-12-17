package net.sabafly.mailBox.schedule;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.notification.NotificationService;
import net.sabafly.mailBox.service.MailServiceImpl;
import net.sabafly.mailBox.storage.StorageMapper;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.UserStore;
import net.sabafly.mailbox.api.storage.DataStoreCapabilities;
import net.sabafly.mailbox.api.storage.NotificationEvent;
import net.sabafly.mailbox.api.storage.NotificationStore;
import net.sabafly.mailbox.api.storage.NotificationSubscription;
import net.sabafly.mailbox.api.storage.TemplateStore;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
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
                mock(MailBox.class),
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
                mock(MailBox.class),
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
                mock(MailBox.class),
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
                mock(MailBox.class),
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
                mock(MailBox.class),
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
                mock(MailBox.class),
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
                mock(MailBox.class),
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
                mock(MailBox.class),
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
                mock(MailBox.class),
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
}
