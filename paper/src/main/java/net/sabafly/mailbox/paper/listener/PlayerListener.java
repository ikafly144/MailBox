package net.sabafly.mailbox.paper.listener;

import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.common.schedule.ScheduleManager;
import net.sabafly.mailbox.common.service.PlayerMailStatsCache;
import net.sabafly.mailbox.common.service.TemplateServiceImpl;
import net.sabafly.mailbox.common.service.UserServiceImpl;
import net.sabafly.mailbox.api.event.PlayerRegisterEvent;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.PlayerUser;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.NullMarked;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletionException;

@NullMarked
public class PlayerListener implements Listener {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlayerListener.class);

    private final ScheduleManager scheduleManager;
    private final PlayerMailStatsCache statsCache;
    private final TemplateServiceImpl templateService;
    private final UserServiceImpl userService;
    private Plugin plugin;

    public PlayerListener(
            ScheduleManager scheduleManager,
            PlayerMailStatsCache statsCache,
            TemplateServiceImpl templateService,
            UserServiceImpl userService) {
        this.scheduleManager = Objects.requireNonNull(scheduleManager, "scheduleManager");
        this.statsCache = Objects.requireNonNull(statsCache, "statsCache");
        this.templateService = Objects.requireNonNull(templateService, "templateService");
        this.userService = Objects.requireNonNull(userService, "userService");
    }

    public void register(Plugin plugin) {
        this.plugin = plugin;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlayerLogin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Bukkit.getAsyncScheduler().runNow(plugin, _ -> handlePlayerJoinAsync(player));
    }

    void handlePlayerJoinAsync(Player player) {
        PlayerUser user = resolveOrAutoRegister(player);
        if (user == null || !user.isActive()) {
            return;
        }
        statsCache.warmUp(player.getUniqueId());
        try {
            templateService.deliverActiveAnnouncements(user);
        } catch (Exception e) {
            LOGGER.warn("Failed to deliver active announcements on login for {} ({})",
                    player.getName(), player.getUniqueId(), e);
        }
        scheduleManager.checkNotify(player.getUniqueId(), user, true);
    }

    private PlayerUser resolveOrAutoRegister(Player player) {
        Optional<PlayerUser> synced = userService.syncPlayerProfile(player.getUniqueId(), player.getName()).join();
        if (synced.isPresent()) {
            return synced.get();
        }
        if (!MailBoxPaper.config().registration.autoRegisterOnJoin) {
            return null;
        }
        try {
            return userService.registerPlayer(player.getUniqueId(), player.getName(), PlayerRegisterEvent.Source.AUTO_JOIN).join();
        } catch (CompletionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof MailException mailEx) {
                if (mailEx.errorCode() == MailException.ErrorCode.CANCELLED) {
                    return null;
                }
                if (mailEx.errorCode() == MailException.ErrorCode.USER_ALREADY_EXISTS) {
                    return userService.syncPlayerProfile(player.getUniqueId(), player.getName()).join().orElse(null);
                }
            }
            LOGGER.warn("Failed to auto-register player {} ({}) on join",
                    player.getName(), player.getUniqueId(), cause != null ? cause : e);
            return null;
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        statsCache.evict(event.getPlayer().getUniqueId());
    }
}
