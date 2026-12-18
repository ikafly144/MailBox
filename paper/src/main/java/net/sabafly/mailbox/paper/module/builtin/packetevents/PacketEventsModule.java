package net.sabafly.mailbox.paper.module.builtin.packetevents;

import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.common.configuration.LegacyConfigMigrator;
import net.sabafly.mailbox.paper.module.extension.ExtensionRegistration;
import net.sabafly.mailbox.paper.module.extension.ModuleExtensions;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModulePhase;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Built-in module that registers the PacketEvents toast
 * {@link net.sabafly.mailbox.paper.notification.NotificationChannel} into
 * {@link ModuleExtensions}.
 */
@NullMarked
public final class PacketEventsModule implements MailBoxModule {

    public static final String ID = "packetevents";

    private final MailBoxPaper plugin;
    private final ModuleExtensions extensions;
    private final LegacyConfigMigrator legacyConfigMigrator;
    private final Object stateLock = new Object();
    private boolean active;
    private @Nullable Path configFile;
    private @Nullable PacketEventsToastChannel channel;
    private @Nullable ExtensionRegistration channelRegistration;

    public PacketEventsModule(MailBoxPaper plugin, ModuleExtensions extensions) {
        this(plugin, extensions, LegacyConfigMigrator.NO_OP);
    }

    public PacketEventsModule(
            MailBoxPaper plugin,
            ModuleExtensions extensions,
            LegacyConfigMigrator legacyConfigMigrator) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.extensions = Objects.requireNonNull(extensions, "extensions");
        this.legacyConfigMigrator = Objects.requireNonNull(legacyConfigMigrator, "legacyConfigMigrator");
    }

    public static ModuleDescriptor descriptor(String version, List<String> authors) {
        return ModuleDescriptor.builder(ID, "PacketEvents Integration", version)
                .description("Registers toast notification channel via PacketEvents")
                .authors(authors)
                .platforms(List.of("paper"))
                .build();
    }

    @Override
    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
        Path cfgPath = context.dataDirectory().resolve("config.yml");
        ToastChannelConfig toastConfig = ToastChannelConfig.loadOrMigrate(cfgPath, legacyConfigMigrator);
        synchronized (stateLock) {
            active = true;
            configFile = cfgPath;
        }
        ThreadUtils.runSync(() -> {
            synchronized (stateLock) {
                if (!active) {
                    return;
                }
            }
            if (!plugin.getServer().getPluginManager().isPluginEnabled("packetevents")) {
                return;
            }
            try {
                PacketEventsToastChannel toastChannel =
                        new PacketEventsToastChannel(plugin, MailBoxPaper::messages, toastConfig);
                if (toastChannel.isAvailable()) {
                    synchronized (stateLock) {
                        if (!active) {
                            return;
                        }
                        if (channelRegistration != null) {
                            channelRegistration.unregister();
                        }
                        channel = toastChannel;
                        channelRegistration = extensions.registerNotificationChannel(toastChannel);
                    }
                    context.logger().info("PacketEvents found! Toast notification channel ('toast') enabled.");
                } else {
                    context.logger().warn(
                            "PacketEvents plugin is present but not initialized. Toast channel unavailable.");
                }
            } catch (Throwable t) {
                context.logger().error(
                        "Failed to initialize PacketEvents toast notification channel.",
                        t);
            }
        });
    }

    @Override
    public void onReload() {
        Path path;
        PacketEventsToastChannel ch;
        synchronized (stateLock) {
            path = configFile;
            ch = channel;
        }
        if (path != null && ch != null) {
            ch.updateConfig(ToastChannelConfig.loadOrMigrate(path, legacyConfigMigrator));
        }
    }

    @Override
    public void onDisable() {
        ExtensionRegistration reg;
        synchronized (stateLock) {
            active = false;
            reg = channelRegistration;
            channelRegistration = null;
            channel = null;
        }
        if (reg != null) {
            reg.unregister();
        }
    }
}
