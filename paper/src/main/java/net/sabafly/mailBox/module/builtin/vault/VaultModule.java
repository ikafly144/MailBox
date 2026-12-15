package net.sabafly.mailBox.module.builtin.vault;

import net.milkbowl.vault.economy.Economy;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.module.extension.EconomyProvider;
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
 * Built-in module that bridges VaultUnlocked's {@code vault2} {@link net.milkbowl.vault2.economy.Economy}
 * service—or legacy Vault's {@link Economy} when Vault2 is unavailable—into
 * {@link ModuleExtensions} as an {@link EconomyProvider}.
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
        return ModuleDescriptor.builder(ID, "Vault Integration", version)
                .description("Provides economy support via VaultUnlocked (vault2) with legacy Vault fallback")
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
            EconomyProvider provider = resolveVault2Provider(context, currencyMappingFile);
            if (provider == null) {
                provider = resolveLegacyVaultProvider(context);
            }
            if (provider == null) {
                if (plugin.getServer().getPluginManager().getPlugin("Vault") != null) {
                    context.logger().warn("Vault plugin detected, but no Economy provider is registered.");
                }
                return;
            }
            synchronized (stateLock) {
                if (!active) {
                    return;
                }
                unregisterActiveExtensionsLocked();
                economyRegistration = extensions.registerEconomyProvider(provider);
            }
        });
    }

    private @Nullable EconomyProvider resolveVault2Provider(ModuleContext context, Path currencyMappingFile) {
        try {
            RegisteredServiceProvider<net.milkbowl.vault2.economy.Economy> registration =
                    plugin.getServer().getServicesManager().getRegistration(net.milkbowl.vault2.economy.Economy.class);
            if (registration == null || registration.getProvider() == null) {
                return null;
            }
            net.milkbowl.vault2.economy.Economy economy = registration.getProvider();
            context.logger().info("VaultUnlocked (vault2) Economy provider '{}' found! Enabling support.",
                    economy.getName());
            return new VaultEconomyProvider(economy, plugin.getName(), currencyMappingFile);
        } catch (NoClassDefFoundError e) {
            return null;
        }
    }

    private @Nullable EconomyProvider resolveLegacyVaultProvider(ModuleContext context) {
        try {
            RegisteredServiceProvider<Economy> registration =
                    plugin.getServer().getServicesManager().getRegistration(Economy.class);
            if (registration == null || registration.getProvider() == null) {
                return null;
            }
            Economy economy = registration.getProvider();
            context.logger().info("Legacy Vault Economy provider '{}' found (vault2 unavailable)! Enabling fallback support.",
                    economy.getName());
            return new LegacyVaultEconomyProvider(economy);
        } catch (NoClassDefFoundError e) {
            return null;
        }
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
