package net.sabafly.mailbox.paper.listener;

import net.sabafly.mailbox.common.platform.PlatformEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.NullMarked;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Thin Paper event bridge forwarding Bukkit player join/quit events to
 * {@link PlatformEvent} handlers in {@code mailbox-common}.
 */
@NullMarked
public final class PlayerListener implements Listener {

    private final Consumer<PlatformEvent> eventSink;

    public PlayerListener(Consumer<PlatformEvent> eventSink) {
        this.eventSink = Objects.requireNonNull(eventSink, "eventSink");
    }

    public void register(Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin");
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        eventSink.accept(new PlatformEvent.PlayerJoin(player.getUniqueId(), player.getName()));
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        eventSink.accept(new PlatformEvent.PlayerQuit(event.getPlayer().getUniqueId()));
    }
}
