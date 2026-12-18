package net.sabafly.mailbox.paper.module.builtin.vault;

import net.milkbowl.vault.economy.Economy;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.paper.module.extension.EconomyProvider;
import net.sabafly.mailbox.paper.module.extension.ExtensionRegistration;
import net.sabafly.mailbox.paper.module.extension.ModuleExtensions;
import net.sabafly.mailbox.paper.utils.ThreadUtils;
import net.sabafly.mailbox.api.module.MailBoxModule;
import net.sabafly.mailbox.api.module.ModuleContext;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import net.sabafly.mailbox.api.module.ModulePhase;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Built-in module that bridges VaultUnlocked's {@code vault2}
 * {@link net.milkbowl.vault2.economy.Economy} service (namespace {@code vault2},
 * priority 10) and legacy Vault's {@link Economy} service (namespace
 * {@code vault}, priority 0) into {@link ModuleExtensions}. When both services
 * are available, both providers are registered simultaneously.
 */
@NullMarked
public final class VaultModule implements MailBoxModule {

    public static final String ID = "vault";

    private final MailBoxPaper plugin;
    private final ModuleExtensions extensions;
    private final Object stateLock = new Object();
    private boolean active;
    private final List<ExtensionRegistration> economyRegistrations = new ArrayList<>();

    public VaultModule(MailBoxPaper plugin, ModuleExtensions extensions) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.extensions = Objects.requireNonNull(extensions, "extensions");
    }

    public static ModuleDescriptor descriptor(String version, List<String> authors) {
        return ModuleDescriptor.builder(ID, "Vault Integration", version)
                .description("Provides economy support via VaultUnlocked (vault2) and legacy Vault (vault)")
                .authors(authors)
                .platforms(List.of("paper"))
                .build();
    }

    @Override
    public void onEnable(ModuleContext<ModulePhase.Runtime> context) {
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
            List<EconomyProvider> providers = new ArrayList<>(2);
            EconomyProvider vault2Provider = resolveVault2Provider(context, currencyMappingFile);
            if (vault2Provider != null) {
                providers.add(vault2Provider);
            }
            EconomyProvider legacyVaultProvider = resolveLegacyVaultProvider(context);
            if (legacyVaultProvider != null) {
                providers.add(legacyVaultProvider);
            }
            if (providers.isEmpty()) {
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
                for (EconomyProvider provider : providers) {
                    economyRegistrations.add(extensions.registerEconomyProvider(provider));
                }
            }
        });
    }

    private @Nullable EconomyProvider resolveVault2Provider(ModuleContext<?> context, Path currencyMappingFile) {
        try {
            RegisteredServiceProvider<net.milkbowl.vault2.economy.Economy> registration =
                    plugin.getServer().getServicesManager().getRegistration(net.milkbowl.vault2.economy.Economy.class);
            if (registration == null || registration.getProvider() == null) {
                return null;
            }
            net.milkbowl.vault2.economy.Economy economy = registration.getProvider();
            context.logger().info("VaultUnlocked (vault2) Economy provider '{}' found! Registering under 'vault2'.",
                    economy.getName());
            return new VaultEconomyProvider(economy, plugin.getName(), currencyMappingFile);
        } catch (NoClassDefFoundError e) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private @Nullable EconomyProvider resolveLegacyVaultProvider(ModuleContext<?> context) {
        try {
            RegisteredServiceProvider<Economy> registration =
                    plugin.getServer().getServicesManager().getRegistration(Economy.class);
            if (registration == null || registration.getProvider() == null) {
                return null;
            }
            Economy economy = registration.getProvider();
            context.logger().info("Legacy Vault Economy provider '{}' found! Registering under 'vault'.",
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
        for (ExtensionRegistration reg : economyRegistrations) {
            reg.unregister();
        }
        economyRegistrations.clear();
    }
}
