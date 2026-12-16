package net.sabafly.mailBox.listener;

import net.sabafly.mailBox.mail.PlayerMailUser;
import net.sabafly.mailBox.schedule.ScheduleManager;
import net.sabafly.mailBox.service.PlayerMailStatsCache;
import net.sabafly.mailBox.service.TemplateServiceImpl;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.NullMarked;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;

import static net.sabafly.mailBox.MailBox.dataStore;
import static net.sabafly.mailBox.storage.StorageFutures.await;

@NullMarked
public class PlayerListener implements Listener {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlayerListener.class);

    private final ScheduleManager scheduleManager;
    private final PlayerMailStatsCache statsCache;
    private final TemplateServiceImpl templateService;
    private Plugin plugin;

    public PlayerListener(
            ScheduleManager scheduleManager,
            PlayerMailStatsCache statsCache,
            TemplateServiceImpl templateService) {
        this.scheduleManager = Objects.requireNonNull(scheduleManager, "scheduleManager");
        this.statsCache = Objects.requireNonNull(statsCache, "statsCache");
        this.templateService = Objects.requireNonNull(templateService, "templateService");
    }

    public void register(Plugin plugin) {
        this.plugin = plugin;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlayerLogin(PlayerJoinEvent event) {
        var player = event.getPlayer();
        statsCache.warmUp(player.getUniqueId());
        var mailUser = new PlayerMailUser(player, PlayerMailUser.keyOf(player));
        Bukkit.getAsyncScheduler().runNow(plugin, _ -> {
            var user = await(dataStore().users().getOrCreateUser(mailUser));
            try {
                templateService.deliverActiveAnnouncements(user);
            } catch (Exception e) {
                LOGGER.warn("Failed to deliver active announcements on login for {} ({})",
                        player.getName(), player.getUniqueId(), e);
            }
            scheduleManager.checkNotify(player, user, true);
        });
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        statsCache.evict(event.getPlayer().getUniqueId());
    }
}
