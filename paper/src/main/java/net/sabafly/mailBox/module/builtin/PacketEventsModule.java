package net.sabafly.mailBox.module.builtin;

import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.notification.PacketEventsToastNotifier;
import net.sabafly.mailBox.notification.ToastNotifier;
import net.sabafly.mailBox.utils.ThreadUtils;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Built-in module that enables PacketEvents toast notifications.
 */
@NullMarked
public final class PacketEventsModule implements MailBoxModule {

    public static final String ID = "packetevents";

    private final MailBox plugin;
    private final AtomicReference<ToastNotifier> toastNotifier;
    private final Object stateLock = new Object();
    private boolean active;
    private volatile boolean available;

    public PacketEventsModule(MailBox plugin, AtomicReference<ToastNotifier> toastNotifier) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.toastNotifier = Objects.requireNonNull(toastNotifier, "toastNotifier");
    }

    public static ModuleDescriptor descriptor(String version, List<String> authors) {
        return ModuleDescriptor.builder(ID, "PacketEvents Integration", version)
                .description("Enables toast notifications via PacketEvents")
                .authors(authors)
                .platforms(List.of("paper"))
                .build();
    }

    public boolean isAvailable() {
        return available;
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
                        toastNotifier.set(notifier);
                        available = true;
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
        synchronized (stateLock) {
            active = false;
            available = false;
            toastNotifier.set(ToastNotifier.NO_OP);
        }
    }
}
