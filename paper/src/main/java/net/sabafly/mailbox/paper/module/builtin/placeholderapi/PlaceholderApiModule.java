package net.sabafly.mailbox.paper.module.builtin.placeholderapi;

import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.common.module.extension.ExtensionRegistration;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.common.service.PlayerMailStatsCache;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModulePhase;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * Built-in module that registers MailBox PlaceholderAPI expansions and a
 * {@link PlaceholderApiResolver} into {@link ModuleExtensions}.
 */
@NullMarked
public final class PlaceholderApiModule implements MailBoxModule {

    public static final String ID = "placeholderapi";

    private final MailBoxPaper plugin;
    private final PlayerMailStatsCache statsCache;
    private final ModuleExtensions extensions;
    private final Object stateLock = new Object();
    private boolean active;
    private @Nullable Runnable expansionUnregister;
    private @Nullable ExtensionRegistration resolverRegistration;

    public PlaceholderApiModule(
            MailBoxPaper plugin,
            PlayerMailStatsCache statsCache,
            ModuleExtensions extensions) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.statsCache = Objects.requireNonNull(statsCache, "statsCache");
        this.extensions = Objects.requireNonNull(extensions, "extensions");
    }

    public static ModuleDescriptor descriptor(String version, List<String> authors) {
        return ModuleDescriptor.builder(ID, "PlaceholderAPI Integration", version)
                .description("Registers %mailbox_*% placeholders via PlaceholderAPI")
                .authors(authors)
                .platforms(List.of("paper"))
                .build();
    }

    @Override
    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
        synchronized (stateLock) {
            active = true;
        }
        ThreadUtils.runSync(() -> {
            synchronized (stateLock) {
                if (!active) {
                    return;
                }
            }
            if (!plugin.getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                return;
            }
            context.logger().info("PlaceholderAPI found! Enabling support for it.");
            ExtensionRegistration reg;
            synchronized (stateLock) {
                if (!active) {
                    return;
                }
                if (resolverRegistration != null) {
                    resolverRegistration.unregister();
                }
                reg = extensions.registerPlaceholderResolver(new PlaceholderApiResolver());
                resolverRegistration = reg;
            }
            try {
                String authors = String.join(", ", plugin.getPluginMeta().getAuthors());
                String version = plugin.getPluginMeta().getVersion();
                var expansion = new MailBoxPlaceholderExpansion(
                        authors, version, statsCache, MailBoxPaper::config, MailBoxPaper::messages);
                if (expansion.register()) {
                    Runnable unregister = expansion::unregister;
                    Runnable previous;
                    synchronized (stateLock) {
                        if (!active) {
                            safeRun(unregister, context);
                            return;
                        }
                        previous = expansionUnregister;
                        expansionUnregister = unregister;
                    }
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
        Runnable unregisterExpansion;
        ExtensionRegistration unregisterResolver;
        synchronized (stateLock) {
            active = false;
            unregisterExpansion = expansionUnregister;
            expansionUnregister = null;
            unregisterResolver = resolverRegistration;
            resolverRegistration = null;
        }
        if (unregisterResolver != null) {
            unregisterResolver.unregister();
        }
        if (unregisterExpansion != null) {
            try {
                unregisterExpansion.run();
            } catch (Throwable t) {
                MailBoxPaper.logger().warn("Failed to unregister PlaceholderAPI expansion", t);
            }
        }
    }

    private static void safeRun(Runnable action, ModuleContext<?> context) {
        try {
            action.run();
        } catch (Throwable t) {
            context.logger().warn("Failed to unregister PlaceholderAPI expansion", t);
        }
    }
}
