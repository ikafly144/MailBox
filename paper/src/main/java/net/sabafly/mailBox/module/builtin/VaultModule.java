package net.sabafly.mailBox.module.builtin;

import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.utils.EconomyUtils;
import net.sabafly.mailBox.utils.ThreadUtils;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Built-in module that hooks into Vault for economy support.
 */
@NullMarked
public final class VaultModule implements MailBoxModule {

    public static final String ID = "vault";

    private final MailBox plugin;
    private final AtomicBoolean active = new AtomicBoolean(false);
    private volatile boolean available;

    public VaultModule(MailBox plugin) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
    }

    public static ModuleDescriptor descriptor(String version, List<String> authors) {
        return ModuleDescriptor.builder(ID, "Vault Integration", version)
                .description("Provides economy support via Vault")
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
            if (plugin.getServer().getPluginManager().getPlugin("Vault") == null) {
                return;
            }
            context.logger().info("Vault found! Enabling support for it.");
            try {
                EconomyUtils.getEconomy();
            } catch (Exception e) {
                context.logger().error("Failed to load Vault economy", e);
                context.logger().warn("May be caused by missing economy plugin or incorrect configuration.");
                return;
            }
            if (active.get()) {
                available = true;
            }
        });
    }

    @Override
    public void onDisable() {
        active.set(false);
        available = false;
    }
}
