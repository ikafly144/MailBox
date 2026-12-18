package net.sabafly.mailbox.common.schedule;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CommandContent;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.api.storage.AutoSendTemplateHeader;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.DataStoreCapabilities;
import net.sabafly.mailbox.api.storage.NotificationEvent;
import net.sabafly.mailbox.api.storage.NotificationStore;
import net.sabafly.mailbox.api.storage.NotificationSubscription;
import net.sabafly.mailbox.api.storage.StoredAttachment;
import net.sabafly.mailbox.api.storage.StoredMail;
import net.sabafly.mailbox.api.storage.StoredMailTemplate;
import net.sabafly.mailbox.api.storage.TemplateStore;
import net.sabafly.mailbox.api.storage.UserStore;
import net.sabafly.mailbox.api.storage.UserTemplateKey;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.mail.MailTemplateImpl;
import net.sabafly.mailbox.common.model.SimplePlayerMailUser;
import net.sabafly.mailbox.common.model.SimplePluginMailUser;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.common.notification.NotificationService;
import net.sabafly.mailbox.common.storage.AttachmentCodec;
import net.sabafly.mailbox.common.storage.StorageMapper;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ScheduleManagerTest {

    private record ScheduledEntry(Runnable task, long initialDelay, long period, TimeUnit unit, ScheduledHandle handle) {
    }

    private static final class RecordingScheduler implements PlatformScheduler {
        final List<ScheduledEntry> entries = new ArrayList<>();

        @Override
        public ScheduledHandle scheduleAtFixedRate(Runnable task, long initialDelay, long period, TimeUnit unit) {
            ScheduledHandle handle = mock(ScheduledHandle.class);
            entries.add(new ScheduledEntry(task, initialDelay, period, unit, handle));
            return handle;
        }

        @Override
        public void runAsyncNow(Runnable task) {
            task.run();
        }

        @Override
        public void runForPlayerSync(UUID playerId, Runnable task) {
            task.run();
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

    private static final class FakeCommandAttachment implements CommonAttachment<CommandContent> {
        private final UUID id;
        private final String name;
        private final String command;
        private final boolean template;
        private boolean opened;
        private @Nullable LocalDateTime receivedTime;
        private @Nullable Duration expireDuration;

        FakeCommandAttachment(UUID id, String name, String command, boolean template, @Nullable Duration expireDuration) {
            this.id = id;
            this.name = name;
            this.command = command;
            this.template = template;
            this.expireDuration = expireDuration;
        }

        @Override
        public UUID getId() { return id; }
        @Override
        public AttachmentType getType() { return AttachmentType.COMMAND; }
        @Override
        public Component getName() { return Component.text(name); }
        @Override
        public String getPlainName() { return name; }
        @Override
        public boolean opened() { return opened; }
        @Override
        public void setOpened(boolean opened) { this.opened = opened; }
        @Override
        public @Nullable LocalDateTime getReceivedTime() { return receivedTime; }
        @Override
        public void setReceivedTime(LocalDateTime receivedTime) { this.receivedTime = receivedTime; }
        @Override
        public boolean isTemplate() { return template; }
        @Override
        public boolean isExpired() { return false; }
        @Override
        public @Nullable Duration expireDuration() { return expireDuration; }
        @Override
        public void setExpireDuration(@Nullable Duration expireDuration) { this.expireDuration = expireDuration; }
        @Override
        public CommonAttachment<CommandContent> create(boolean opened) {
            FakeCommandAttachment copy = new FakeCommandAttachment(UUID.randomUUID(), name, command, false, expireDuration);
            copy.setOpened(opened);
            return copy;
        }
        @Override
        public CommonAttachment<CommandContent> createTemplateCopy() {
            return new FakeCommandAttachment(UUID.randomUUID(), name, command, true, expireDuration);
        }
        @Override
        public boolean checkRequirement(UUID playerId) { return true; }
        @Override
        public boolean consumeRequirement(UUID playerId) { return true; }
        @Override
        public void apply(UUID playerId) {}
        @Override
        public CommandContent content() { return new CommandContent(command); }
        @Override
        public MailItem icon() { return mock(MailItem.class); }
        @Override
        public Component format() { return Component.text(name); }
    }

    private static StorageMapper testMapper() {
        AttachmentCodec codec = new AttachmentCodec() {
            @Override
            public StoredAttachment toStoredAttachment(CommonAttachment<?> attachment) {
                byte[] data = attachment.getPlainName().getBytes(StandardCharsets.UTF_8);
                return StoredAttachment.fromRawBytes(
                        attachment.getId(),
                        attachment.getType(),
                        attachment.getPlainName(),
                        "ICON".getBytes(StandardCharsets.UTF_8),
                        data,
                        attachment.opened(),
                        attachment.getReceivedTime(),
                        attachment.expireDuration());
            }

            @Override
            public CommonAttachment<?> fromStoredAttachment(StoredAttachment stored) {
                return new FakeCommandAttachment(
                        stored.id(),
                        stored.displayName(),
                        new String(stored.toBlobBytes(), StandardCharsets.UTF_8),
                        true,
                        stored.expireDuration());
            }

            @Override
            public CommonAttachment<?> fromApi(Attachment<?> attachment) {
                return new FakeCommandAttachment(
                        UUID.randomUUID(),
                        attachment.name(),
                        "say hi",
                        false,
                        attachment.expireDuration());
            }
        };
        return new StorageMapper(codec);
    }

    private static SimplePlayerMailUser playerMailUser(UUID id, String name, UserStatus status) {
        return new SimplePlayerMailUser(id, Key.key("minecraft", MailUser.sanitizeName(name)), status, name);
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
                store,
                testMapper(),
                () -> {},
                mock(NotificationService.class),
                _ -> {},
                scheduler,
                _ -> false,
                List::of,
                (_, _) -> TriState.NOT_SET);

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
                store,
                testMapper(),
                () -> {},
                mock(NotificationService.class),
                _ -> {},
                scheduler,
                _ -> false,
                List::of,
                (_, _) -> TriState.NOT_SET);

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
                store,
                testMapper(),
                () -> {},
                mock(NotificationService.class),
                _ -> {},
                scheduler,
                _ -> false,
                List::of,
                (_, _) -> TriState.NOT_SET);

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
                store,
                testMapper(),
                () -> {},
                mock(NotificationService.class),
                _ -> {},
                scheduler,
                _ -> false,
                List::of,
                (_, _) -> TriState.NOT_SET);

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
                store,
                testMapper(),
                () -> {},
                mock(NotificationService.class),
                _ -> {},
                scheduler,
                _ -> false,
                List::of,
                (_, _) -> TriState.NOT_SET);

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
        Set<UUID> onlinePlayers = Set.of(onlineId);

        ScheduleManager manager = new ScheduleManager(
                store,
                testMapper(),
                () -> {},
                notificationService,
                invalidated::add,
                new RecordingScheduler(),
                onlinePlayers::contains,
                () -> onlinePlayers,
                (_, _) -> TriState.NOT_SET);
        manager.start();

        Consumer<NotificationEvent> listener = listenerRef.get();
        assertNotNull(listener);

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
        verify(notificationService, times(1)).notifyNewMail(onlineId, 2);
        verifyNoMoreInteractions(notificationService);

        manager.stop();

        listener.accept(NotificationEvent.newMail(onlineId, 5));
        assertEquals(4, invalidated.size());
        verifyNoMoreInteractions(notificationService);
    }

    @Test
    void pushNotificationIsolatesExceptionsAndHandlesInactiveOrFailingSubscribe() {
        UUID onlineId = UUID.randomUUID();
        NotificationService notificationService = mock(NotificationService.class);
        doThrow(new RuntimeException("channel failure")).when(notificationService).notifyNewMail(onlineId, 1);

        DataStore failingStore = mock(DataStore.class);
        NotificationStore failingNotifStore = mock(NotificationStore.class);
        when(failingStore.id()).thenReturn("broken-push");
        when(failingStore.capabilities()).thenReturn(DataStoreCapabilities.fullProxy());
        when(failingStore.notifications()).thenReturn(failingNotifStore);
        when(failingNotifStore.subscribeNotifications(any())).thenThrow(new RuntimeException("broker offline"));

        RecordingScheduler failingScheduler = new RecordingScheduler();
        ScheduleManager failingManager = new ScheduleManager(
                failingStore,
                testMapper(),
                () -> {},
                notificationService,
                _ -> {
                    throw new RuntimeException("cache error");
                },
                failingScheduler,
                onlineId::equals,
                () -> List.of(onlineId),
                (_, _) -> TriState.NOT_SET);

        assertDoesNotThrow(failingManager::start);
        assertFalse(failingManager.isPushSubscriptionActive());
        assertTrue(failingManager.isPeriodicTickActive());
        assertFalse(failingManager.isCodSchedulingActive());
        assertEquals(1, failingScheduler.entries.size());
        assertEquals(1L, failingScheduler.entries.get(0).period());

        assertDoesNotThrow(() -> failingManager.handlePushNotification(NotificationEvent.newMail(onlineId, 1)));
        verify(notificationService).notifyNewMail(onlineId, 1);

        failingManager.stop();

        DataStore noopStore = mock(DataStore.class);
        NotificationStore noopNotifStore = mock(NotificationStore.class);
        when(noopStore.id()).thenReturn("noop-push");
        when(noopStore.capabilities()).thenReturn(DataStoreCapabilities.fullProxy());
        when(noopStore.notifications()).thenReturn(noopNotifStore);
        when(noopNotifStore.subscribeNotifications(any())).thenReturn(NotificationSubscription.noop());

        RecordingScheduler noopScheduler = new RecordingScheduler();
        ScheduleManager noopManager = new ScheduleManager(
                noopStore,
                testMapper(),
                () -> {},
                mock(NotificationService.class),
                _ -> {},
                noopScheduler,
                _ -> false,
                List::of,
                (_, _) -> TriState.NOT_SET);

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
        when(notifStore.subscribeNotifications(any())).thenReturn(new FakeSubscription());
        when(userStore.getUser(activeId)).thenReturn(CompletableFuture.completedFuture(Optional.of(activeUser)));
        when(userStore.getUser(disabledId)).thenReturn(CompletableFuture.completedFuture(Optional.of(disabledUser)));
        when(userStore.getUser(unregisteredId)).thenReturn(CompletableFuture.completedFuture(Optional.empty()));

        Set<UUID> online = Set.of(activeId, disabledId, unregisteredId);
        ScheduleManager manager = new ScheduleManager(
                store,
                testMapper(),
                () -> {},
                notificationService,
                _ -> {},
                new RecordingScheduler(),
                online::contains,
                () -> online,
                (_, _) -> TriState.NOT_SET);
        manager.start();

        manager.handlePushNotification(NotificationEvent.newMail(activeId, 2));
        manager.handlePushNotification(NotificationEvent.newMail(disabledId, 3));
        manager.handlePushNotification(NotificationEvent.newMail(unregisteredId, 1));

        verify(notificationService, times(1)).notifyNewMail(activeId, 2);
        verifyNoMoreInteractions(notificationService);
        manager.stop();
    }

    @Test
    void idlePeriodicTickUsesLightweightProjectionsWithoutHydratingUsersOrTemplates() {
        UUID activeId = UUID.randomUUID();
        UUID disabledId = UUID.randomUUID();
        UUID templateId = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.of(2026, 6, 1, 12, 0, 0);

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
        when(templateStore.getUserTemplateTimesBatch(List.of(activeId), List.of(templateId)))
                .thenReturn(CompletableFuture.completedFuture(
                        Map.of(new UserTemplateKey(activeId, templateId, 1), now.minusMinutes(10))));

        Config cfg = new Config();
        ScheduleManager manager = new ScheduleManager(
                store,
                testMapper(),
                () -> {},
                notificationService,
                _ -> {},
                new RecordingScheduler(),
                id -> activeId.equals(id) || disabledId.equals(id),
                () -> List.of(activeId, disabledId),
                (_, _) -> TriState.NOT_SET,
                () -> cfg,
                () -> false,
                () -> now);

        manager.runPeriodicTick(true, true);

        verify(userStore, times(1)).getActivePlayerUserIds(List.of(activeId, disabledId));
        verify(notificationStore, times(1)).consumeUnreadNotificationCounts(List.of(activeId));
        verify(notificationService, times(1)).notifyNewMail(activeId, 3);
        verify(templateStore, times(1)).getActiveAutoSendTemplateHeaders(now);
        verify(templateStore, times(1)).getUserTemplateTimesBatch(List.of(activeId), List.of(templateId));

        verify(userStore, never()).getUsersByIds(any());
        verify(templateStore, never()).getActiveAutoSendTemplates(any());
        verify(templateStore, never()).getTemplatesByIds(any());
        verify(templateStore, never()).tryDeliverAutoSendMail(any(), any(), anyInt(), any(), any());
    }

    @Test
    void periodicTickReturnsImmediatelyWhenNoOnlinePlayersAreActive() {
        UUID disabledId = UUID.randomUUID();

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
                store,
                testMapper(),
                () -> {},
                mock(NotificationService.class),
                _ -> {},
                new RecordingScheduler(),
                disabledId::equals,
                () -> List.of(disabledId),
                (_, _) -> TriState.NOT_SET,
                Config::new,
                () -> false,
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

        SimplePlayerMailUser vipMailUser = playerMailUser(vipId, "VipUser", UserStatus.ACTIVE);
        SimplePlayerMailUser regularMailUser = playerMailUser(regularId, "RegularUser", UserStatus.ACTIVE);

        StorageMapper mapper = testMapper();

        UUID vipTemplateId = UUID.randomUUID();
        UUID disabledSenderTemplateId = UUID.randomUUID();
        UUID codNoAttachmentId = UUID.randomUUID();
        UUID codCurrencyAttachmentId = UUID.randomUUID();
        UUID validCodTemplateId = UUID.randomUUID();

        CommonAttachment<?> cmdAttachment = new FakeCommandAttachment(
                UUID.randomUUID(), "Reward", "say hi", true, Duration.ofDays(1));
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

        when(templateStore.getUserTemplateTimesBatch(allOnline, List.of(vipTemplateId, validCodTemplateId)))
                .thenReturn(CompletableFuture.completedFuture(Map.of(
                        new UserTemplateKey(alreadyDeliveredId, vipTemplateId, 1), now.minusMinutes(5),
                        new UserTemplateKey(alreadyDeliveredId, validCodTemplateId, 1), now.minusMinutes(5))));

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

        ScheduleManager manager = new ScheduleManager(
                store,
                mapper,
                () -> {},
                mock(NotificationService.class),
                invalidated::add,
                new RecordingScheduler(),
                _ -> false,
                () -> allOnline,
                (id, perm) -> {
                    if ("mail.vip".equals(perm)) {
                        return vipId.equals(id) ? TriState.TRUE : TriState.FALSE;
                    }
                    return TriState.NOT_SET;
                },
                () -> config,
                () -> true,
                () -> now);

        manager.runPeriodicTick(true, true);

        verify(userStore, times(1)).getUsersByIds(Set.of(vipId, regularId));
        verify(templateStore, times(1)).getTemplatesByIds(Set.of(vipTemplateId, validCodTemplateId));
        verify(templateStore, never()).getActiveAutoSendTemplates(any());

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

        SimplePlayerMailUser disabledAfterCheck = playerMailUser(playerId, "RacePlayer", UserStatus.DISABLED);
        StorageMapper mapper = testMapper();

        SimplePluginMailUser disabledSender = SimplePluginMailUser.create(
                UUID.randomUUID(),
                "ShopBot",
                "shop",
                null,
                UserStatus.DISABLED);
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
        when(templateStore.getTemplatesByIds(Set.of(deletedTemplateId, disabledSenderTemplateId)))
                .thenReturn(CompletableFuture.completedFuture(
                        Map.of(disabledSenderTemplateId, mapper.toStoredTemplate(templateWithDisabledSender))));

        ScheduleManager manager = new ScheduleManager(
                store,
                mapper,
                () -> {},
                mock(NotificationService.class),
                _ -> {},
                new RecordingScheduler(),
                _ -> false,
                () -> List.of(playerId),
                (_, _) -> TriState.NOT_SET,
                Config::new,
                () -> false,
                () -> now);

        assertDoesNotThrow(() -> manager.runPeriodicTick(false, true));
        verify(templateStore, never()).tryDeliverAutoSendMail(any(), any(), anyInt(), any(), any());
    }

    @Test
    void noOpSchedulerSkipsPeriodicAndCodTasksWithoutReportingActive() {
        DataStore store = mock(DataStore.class);
        when(store.id()).thenReturn("h2");
        when(store.capabilities()).thenReturn(DataStoreCapabilities.fullLocal());
        when(store.templates()).thenReturn(Optional.of(mock(TemplateStore.class)));

        PlatformScheduler noOp = PlatformScheduler.noOp();
        assertFalse(noOp.supportsScheduledTasks());

        ScheduleManager manager = new ScheduleManager(
                store,
                testMapper(),
                () -> {},
                mock(NotificationService.class),
                _ -> {},
                noOp,
                _ -> false,
                List::of,
                (_, _) -> TriState.NOT_SET,
                Config::new,
                () -> false,
                LocalDateTime::now);

        manager.start();
        assertFalse(manager.isPeriodicSchedulingActive());
        assertFalse(manager.isPeriodicTickActive());
        assertFalse(manager.isCodSchedulingActive());
        manager.stop();
    }
}
