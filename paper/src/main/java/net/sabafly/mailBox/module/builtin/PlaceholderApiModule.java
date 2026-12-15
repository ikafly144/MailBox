package net.sabafly.mailBox.module.builtin;

import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.hook.MailBoxPlaceholderExpansion;
import net.sabafly.mailBox.service.PlayerMailStatsCache;
import net.sabafly.mailBox.utils.ThreadUtils;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Built-in module that registers MailBox PlaceholderAPI expansions.
 */
@NullMarked
public final class PlaceholderApiModule implements MailBoxModule {

    public static final String ID = "placeholderapi";

    private final MailBox plugin;
    private final PlayerMailStatsCache statsCache;
    private final AtomicBoolean active = new AtomicBoolean(false);
    private final AtomicReference<@Nullable Runnable> unregisterAction = new AtomicReference<>();
    private volatile boolean available;

    public PlaceholderApiModule(MailBox plugin, PlayerMailStatsCache statsCache) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.statsCache = Objects.requireNonNull(statsCache, "statsCache");
    }

    public static ModuleDescriptor descriptor(String version, List<String> authors) {
        return ModuleDescriptor.builder(ID, "PlaceholderAPI Integration", version)
                .description("Registers %mailbox_*% placeholders via PlaceholderAPI")
                .authors(authors)
                .platforms(List.of("paper"))
                .build();
    }

    public boolean isAvailable() {
        return available;
    }

    @Override
    public void onEnable(ModuleContext context) {
        active.set(true);
        ThreadUtils.runSync(() -> {
            if (!active.get()) {
                return;
            }
            if (!plugin.getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                return;
            }
            context.logger().info("PlaceholderAPI found! Enabling support for it.");
            available = true;
            try {
                String authors = String.join(", ", plugin.getPluginMeta().getAuthors());
                String version = plugin.getPluginMeta().getVersion();
                var expansion = new MailBoxPlaceholderExpansion(
                        authors, version, statsCache, MailBox::config, MailBox::messages);
                if (expansion.register()) {
                    Runnable unregister = expansion::unregister;
                    if (!active.get()) {
                        unregister.run();
                        available = false;
                        return;
                    }
                    Runnable previous = unregisterAction.getAndSet(unregister);
                    if (previous != null) {
                        safeRun(previous, context);
                    }
                    context.logger().info("Registered MailBox PlaceholderAPI expansion (%mailbox_*%).");
                    for (Player online : Bukkit.getOnlinePlayers()) {
                        statsCache.warmUp(online.getUniqueId());
                    }
                } else {
                    context.logger().warn("Failed to register MailBox PlaceholderAPI expansion.");
                }
            } catch (Throwable t) {
                context.logger().error("Failed to register PlaceholderAPI expansion", t);
            }
        });
    }

    @Override
    public void onDisable() {
        active.set(false);
        available = false;
        Runnable action = unregisterAction.getAndSet(null);
        if (action != null) {
            try {
                action.run();
            } catch (Throwable t) {
                MailBox.logger().warn("Failed to unregister PlaceholderAPI expansion", t);
            }
        }
    }

    private static void safeRun(Runnable action, ModuleContext context) {
        try {
            action.run();
        } catch (Throwable t) {
            context.logger().warn("Failed to unregister previous PlaceholderAPI expansion", t);
        }
    }
}
