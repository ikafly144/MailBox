package net.sabafly.mailbox.common.service;

import net.sabafly.mailbox.api.event.PlayerRegisterEvent;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.platform.PlatformEvent;
import net.sabafly.mailbox.common.schedule.PlatformScheduler;
import net.sabafly.mailbox.common.schedule.ScheduleManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PlayerSessionCoordinatorTest {

    private ScheduleManager scheduleManager;
    private PlayerMailStatsCache statsCache;
    private TemplateServiceImpl templateService;
    private UserServiceImpl userService;
    private Config config;
    private PlayerSessionCoordinator coordinator;

    @BeforeEach
    void setUp() {
        scheduleManager = mock(ScheduleManager.class);
        statsCache = mock(PlayerMailStatsCache.class);
        templateService = mock(TemplateServiceImpl.class);
        userService = mock(UserServiceImpl.class);
        config = new Config();
        coordinator = new PlayerSessionCoordinator(
                scheduleManager,
                statsCache,
                templateService,
                userService,
                PlatformScheduler.noOp(),
                () -> config);
    }

    @Test
    void playerJoinSyncsExistingActiveUserWarmsCacheDeliversAnnouncementsAndNotifies() {
        UUID playerId = UUID.randomUUID();
        PlayerUser activeUser = mock(PlayerUser.class);
        when(activeUser.isActive()).thenReturn(true);
        when(userService.syncPlayerProfile(playerId, "Alice"))
                .thenReturn(CompletableFuture.completedFuture(Optional.of(activeUser)));

        coordinator.handle(new PlatformEvent.PlayerJoin(playerId, "Alice"));

        verify(statsCache).warmUp(playerId);
        verify(templateService).deliverActiveAnnouncements(activeUser);
        verify(scheduleManager).checkNotify(playerId, activeUser, true);
        verify(userService, never()).registerPlayer(any(), any(), any());
    }

    @Test
    void playerJoinSkipsDisabledUser() {
        UUID playerId = UUID.randomUUID();
        PlayerUser disabledUser = mock(PlayerUser.class);
        when(disabledUser.isActive()).thenReturn(false);
        when(userService.syncPlayerProfile(playerId, "Bob"))
                .thenReturn(CompletableFuture.completedFuture(Optional.of(disabledUser)));

        coordinator.handle(new PlatformEvent.PlayerJoin(playerId, "Bob"));

        verify(statsCache, never()).warmUp(any());
        verify(templateService, never()).deliverActiveAnnouncements(any());
        verify(scheduleManager, never()).checkNotify(any(), any(), anyBoolean());
    }

    @Test
    void playerJoinAutoRegistersWhenEnabledAndHandlesDisabledSetting() {
        UUID playerId = UUID.randomUUID();
        when(userService.syncPlayerProfile(playerId, "Charlie"))
                .thenReturn(CompletableFuture.completedFuture(Optional.empty()));

        // Disabled auto-register
        config.registration.autoRegisterOnJoin = false;
        coordinator.handle(new PlatformEvent.PlayerJoin(playerId, "Charlie"));
        verify(userService, never()).registerPlayer(any(), any(), any());

        // Enabled auto-register
        config.registration.autoRegisterOnJoin = true;
        PlayerUser registered = mock(PlayerUser.class);
        when(registered.isActive()).thenReturn(true);
        when(userService.registerPlayer(playerId, "Charlie", PlayerRegisterEvent.Source.AUTO_JOIN))
                .thenReturn(CompletableFuture.completedFuture(registered));

        coordinator.handle(new PlatformEvent.PlayerJoin(playerId, "Charlie"));
        verify(statsCache).warmUp(playerId);
        verify(templateService).deliverActiveAnnouncements(registered);
        verify(scheduleManager).checkNotify(playerId, registered, true);
    }

    @Test
    void playerJoinHandlesCancelledAndRaceAutoRegistrationCleanly() {
        UUID cancelledId = UUID.randomUUID();
        config.registration.autoRegisterOnJoin = true;
        when(userService.syncPlayerProfile(cancelledId, "Cancelled"))
                .thenReturn(CompletableFuture.completedFuture(Optional.empty()));
        when(userService.registerPlayer(cancelledId, "Cancelled", PlayerRegisterEvent.Source.AUTO_JOIN))
                .thenReturn(CompletableFuture.failedFuture(MailException.cancelled("denied")));

        coordinator.handle(new PlatformEvent.PlayerJoin(cancelledId, "Cancelled"));
        verify(statsCache, never()).warmUp(cancelledId);

        UUID raceId = UUID.randomUUID();
        PlayerUser racedUser = mock(PlayerUser.class);
        when(racedUser.isActive()).thenReturn(true);
        when(userService.syncPlayerProfile(raceId, "Raced"))
                .thenReturn(CompletableFuture.completedFuture(Optional.empty()))
                .thenReturn(CompletableFuture.completedFuture(Optional.of(racedUser)));
        when(userService.registerPlayer(raceId, "Raced", PlayerRegisterEvent.Source.AUTO_JOIN))
                .thenReturn(CompletableFuture.failedFuture(MailException.userAlreadyExists(raceId.toString())));

        coordinator.handle(new PlatformEvent.PlayerJoin(raceId, "Raced"));
        verify(statsCache).warmUp(raceId);
        verify(scheduleManager).checkNotify(raceId, racedUser, true);
    }

    @Test
    void playerJoinContinuesNotifyEvenIfAnnouncementDeliveryThrows() {
        UUID playerId = UUID.randomUUID();
        PlayerUser activeUser = mock(PlayerUser.class);
        when(activeUser.isActive()).thenReturn(true);
        when(userService.syncPlayerProfile(playerId, "Dana"))
                .thenReturn(CompletableFuture.completedFuture(Optional.of(activeUser)));
        doThrow(new RuntimeException("boom")).when(templateService).deliverActiveAnnouncements(activeUser);

        coordinator.handle(new PlatformEvent.PlayerJoin(playerId, "Dana"));

        verify(statsCache).warmUp(playerId);
        verify(scheduleManager).checkNotify(eq(playerId), eq(activeUser), eq(true));
    }

    @Test
    void playerQuitEvictsStatsCache() {
        UUID playerId = UUID.randomUUID();
        coordinator.handle(new PlatformEvent.PlayerQuit(playerId));
        verify(statsCache).evict(playerId);
    }
}
