package net.sabafly.mailbox.common.service;

import net.sabafly.mailbox.api.event.PlayerRegisterEvent;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.platform.PlatformEvent;
import net.sabafly.mailbox.common.schedule.PlatformScheduler;
import net.sabafly.mailbox.common.schedule.ScheduleManager;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

/**
 * Platform-independent coordinator for player join/quit lifecycle workflows:
 * profile sync, optional auto-registration, inbox stats cache warmup/eviction,
 * active announcement delivery, and login notification dispatch.
 */
@NullMarked
public final class PlayerSessionCoordinator {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlayerSessionCoordinator.class);

    private final ScheduleManager scheduleManager;
    private final PlayerMailStatsCache statsCache;
    private final TemplateServiceImpl templateService;
    private final UserServiceImpl userService;
    private final PlatformScheduler scheduler;
    private final Supplier<Config> configSupplier;

    public PlayerSessionCoordinator(
            ScheduleManager scheduleManager,
            PlayerMailStatsCache statsCache,
            TemplateServiceImpl templateService,
            UserServiceImpl userService,
            PlatformScheduler scheduler,
            Supplier<Config> configSupplier) {
        this.scheduleManager = Objects.requireNonNull(scheduleManager, "scheduleManager");
        this.statsCache = Objects.requireNonNull(statsCache, "statsCache");
        this.templateService = Objects.requireNonNull(templateService, "templateService");
        this.userService = Objects.requireNonNull(userService, "userService");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
    }

    public void handle(PlatformEvent event) {
        Objects.requireNonNull(event, "event");
        switch (event) {
            case PlatformEvent.PlayerJoin join -> onPlayerJoin(join.playerId(), join.playerName());
            case PlatformEvent.PlayerQuit quit -> onPlayerQuit(quit.playerId());
        }
    }

    public void onPlayerJoin(UUID playerId, String playerName) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(playerName, "playerName");
        scheduler.runAsyncNow(() -> handlePlayerJoinAsync(playerId, playerName));
    }

    public void onPlayerQuit(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        statsCache.evict(playerId);
    }

    void handlePlayerJoinAsync(UUID playerId, String playerName) {
        PlayerUser user = resolveOrAutoRegister(playerId, playerName);
        if (user == null || !user.isActive()) {
            return;
        }
        statsCache.warmUp(playerId);
        try {
            templateService.deliverActiveAnnouncements(user);
        } catch (Exception e) {
            LOGGER.warn("Failed to deliver active announcements on login for {} ({})",
                    playerName, playerId, e);
        }
        scheduleManager.checkNotify(playerId, user, true);
    }

    private @Nullable PlayerUser resolveOrAutoRegister(UUID playerId, String playerName) {
        Optional<PlayerUser> synced = userService.syncPlayerProfile(playerId, playerName).join();
        if (synced.isPresent()) {
            return synced.get();
        }
        if (!configSupplier.get().registration.autoRegisterOnJoin) {
            return null;
        }
        try {
            return userService.registerPlayer(playerId, playerName, PlayerRegisterEvent.Source.AUTO_JOIN).join();
        } catch (CompletionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof MailException mailEx) {
                if (mailEx.errorCode() == MailException.ErrorCode.CANCELLED) {
                    return null;
                }
                if (mailEx.errorCode() == MailException.ErrorCode.USER_ALREADY_EXISTS) {
                    return userService.syncPlayerProfile(playerId, playerName).join().orElse(null);
                }
            }
            LOGGER.warn("Failed to auto-register player {} ({}) on join",
                    playerName, playerId, cause != null ? cause : e);
            return null;
        }
    }
}
