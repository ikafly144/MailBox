package net.sabafly.mailbox.api.module;

/**
 * Entry point interface implemented by lightweight MailBox modules.
 * <p>
 * JAR-based modules must provide a public no-argument constructor and declare
 * their implementation class in {@code mailbox-module.json}.
 */
public interface MailBoxModule {

    /**
     * Called during Stage 1 bootstrap for modules declared with
     * {@link ModuleDescriptor#storageProvider()} enabled, before the active
     * {@link net.sabafly.mailbox.api.storage.DataStore} and
     * {@link net.sabafly.mailbox.api.MailBoxAPI} are initialized.
     * <p>
     * Use {@link ModulePhase.Bootstrap#registerDataStoreProvider} via
     * {@code context.phase()} to supply custom storage backends.
     */
    default void onBootstrap(ModuleContext<ModulePhase.Bootstrap> context) {
    }

    /**
     * Called once during Stage 2 after instantiation, dependency resolution,
     * and {@link net.sabafly.mailbox.api.MailBoxAPI} initialization, before
     * {@link #onEnable(ModuleContext)}.
     * <p>
     * Register runtime event subscriptions in {@link #onEnable(ModuleContext)}
     * rather than here: if the module is kept disabled (by configuration or
     * disabled dependencies), any subscriptions registered during
     * {@code onLoad} are automatically unsubscribed and the load-time event
     * scope is closed.
     */
    default void onLoad(ModuleContext<ModulePhase.Runtime> context) {
    }

    /**
     * Called when the module is enabled (during Stage 2 startup or via
     * {@link ModuleManager#enable(String)}).
     * <p>
     * Each enable transition receives a fresh scoped {@link ModuleContext#events()}
     * bus whose subscriptions are automatically unsubscribed and closed when
     * the module is disabled.
     */
    default void onEnable(ModuleContext<ModulePhase.Runtime> context) {
    }

    /**
     * Called when the module is disabled (at shutdown or via
     * {@link ModuleManager#disable(String)}). Any event subscriptions
     * registered through {@link ModuleContext#events()} and any
     * {@link net.sabafly.mailbox.api.storage.DataStoreProvider} registrations
     * are automatically cleaned up after this method returns.
     */
    default void onDisable() {
    }

    /**
     * Called when MailBox reloads configuration (e.g. {@code /mail reload})
     * while this module is enabled.
     */
    default void onReload() {
    }
}
