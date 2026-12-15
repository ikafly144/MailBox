package net.sabafly.mailBox.module.builtin.packetevents;

import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.module.extension.ExtensionRegistration;
import net.sabafly.mailBox.module.extension.ModuleExtensions;
import net.sabafly.mailBox.notification.ToastNotifier;
import net.sabafly.mailBox.utils.ThreadUtils;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * Built-in module that registers PacketEvents toast notifications into
 * {@link ModuleExtensions}.
 */
@NullMarked
public final class PacketEventsModule implements MailBoxModule {

    public static final String ID = "packetevents";

    private final MailBox plugin;
    private final ModuleExtensions extensions;
    private final Object stateLock = new Object();
    private boolean active;
    private @Nullable ExtensionRegistration notifierRegistration;

    public PacketEventsModule(MailBox plugin, ModuleExtensions extensions) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.extensions = Objects.requireNonNull(extensions, "extensions");
    }

    public static ModuleDescriptor descriptor(String version, List<String> authors) {
        return ModuleDescriptor.builder(ID, "PacketEvents Integration", version)
                .description("Enables toast notifications via PacketEvents")
                .authors(authors)
                .platforms(List.of("paper"))
                .build();
    }

    @Override
    public void onEnable(ModuleContext context) {
        synchronized (stateLock) {
            active = true;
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
                ToastNotifier notifier = new PacketEventsToastNotifier();
                if (notifier.isAvailable()) {
                    synchronized (stateLock) {
                        if (!active) {
                            return;
                        }
                        if (notifierRegistration != null) {
                            notifierRegistration.unregister();
                        }
                        notifierRegistration = extensions.registerToastNotifier(notifier);
                    }
                    context.logger().info("PacketEvents found! Toast notifications enabled.");
                } else {
                    context.logger().warn(
                            "PacketEvents plugin is present but not initialized. Falling back to chat notifications.");
                }
            } catch (Throwable t) {
                context.logger().error(
                        "Failed to initialize PacketEvents toast notifications. Falling back to chat notifications.",
                        t);
            }
        });
    }

    @Override
    public void onDisable() {
        ExtensionRegistration reg;
        synchronized (stateLock) {
            active = false;
            reg = notifierRegistration;
            notifierRegistration = null;
        }
        if (reg != null) {
            reg.unregister();
        }
    }
}
