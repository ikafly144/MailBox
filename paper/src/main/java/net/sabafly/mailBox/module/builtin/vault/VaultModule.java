package net.sabafly.mailBox.module.builtin.vault;

import net.milkbowl.vault2.economy.Economy;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.module.extension.ExtensionRegistration;
import net.sabafly.mailBox.module.extension.ModuleExtensions;
import net.sabafly.mailBox.utils.ThreadUtils;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Built-in module that bridges VaultUnlocked's {@link Economy} (vault2)
 * service into {@link ModuleExtensions} as an {@code EconomyProvider}.
 */
@NullMarked
public final class VaultModule implements MailBoxModule {

    public static final String ID = "vault";

    private final MailBox plugin;
    private final ModuleExtensions extensions;
    private final Object stateLock = new Object();
    private boolean active;
    private @Nullable ExtensionRegistration economyRegistration;

    public VaultModule(MailBox plugin, ModuleExtensions extensions) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.extensions = Objects.requireNonNull(extensions, "extensions");
    }

    public static ModuleDescriptor descriptor(String version, List<String> authors) {
        return ModuleDescriptor.builder(ID, "VaultUnlocked Integration", version)
                .description("Provides economy support via VaultUnlocked (vault2)")
                .authors(authors)
                .platforms(List.of("paper"))
                .build();
    }

    @Override
    public void onEnable(ModuleContext context) {
        Path currencyMappingFile = context.dataDirectory().resolve("currencies.yml");
        synchronized (stateLock) {
            active = true;
        }
        ThreadUtils.runSync(() -> {
            synchronized (stateLock) {
                if (!active) {
                    return;
                }
            }
            RegisteredServiceProvider<Economy> registration;
            try {
                registration = plugin.getServer().getServicesManager().getRegistration(Economy.class);
            } catch (NoClassDefFoundError e) {
                return;
            }
            if (registration == null || registration.getProvider() == null) {
                if (plugin.getServer().getPluginManager().getPlugin("Vault") != null) {
                    context.logger().warn("Vault plugin detected, but no VaultUnlocked (vault2) Economy provider is registered.");
                }
                return;
            }
            Economy economy = registration.getProvider();
            context.logger().info("VaultUnlocked Economy provider '{}' found! Enabling support.", economy.getName());
            VaultEconomyProvider provider = new VaultEconomyProvider(economy, plugin.getName(), currencyMappingFile);
            synchronized (stateLock) {
                if (!active) {
                    return;
                }
                unregisterActiveExtensionsLocked();
                economyRegistration = extensions.registerEconomyProvider(provider);
            }
        });
    }

    @Override
    public void onDisable() {
        synchronized (stateLock) {
            active = false;
            unregisterActiveExtensionsLocked();
        }
    }

    private void unregisterActiveExtensionsLocked() {
        if (economyRegistration != null) {
            economyRegistration.unregister();
            economyRegistration = null;
        }
    }
}
