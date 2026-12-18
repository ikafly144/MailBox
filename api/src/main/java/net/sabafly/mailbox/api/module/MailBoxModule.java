package net.sabafly.mailbox.api.module;

/**
 * Entry point interface implemented by lightweight MailBox modules.
 * <p>
 * JAR-based modules must provide a public no-argument constructor and declare
 * their implementation class in {@code mailbox-module.json}.
 */
public interface MailBoxModule {

    /**
     * Called once during the host platform's earliest initialization phase
     * (for example Paper's {@code PluginBootstrap#bootstrap} before server
     * registries freeze and before {@link net.sabafly.mailbox.api.storage.DataStore}
     * or {@link net.sabafly.mailbox.api.MailBoxAPI} are initialized).
     * <p>
     * Modules that register platform-level resources (such as Paper dialogs,
     * quick-action tags, or Brigadier commands via {@code PaperBootstrapExtension})
     * should perform those registrations here. Participating in this callback
     * does not prevent a module from also receiving {@link #onBootstrap(ModuleContext)}
     * (for storage providers) or {@link #onLoad(ModuleContext)} / {@link #onEnable(ModuleContext)}
     * (for runtime modules).
     *
     * @param context platform-phase module context
     */
    default void onPlatformInit(ModuleContext<ModulePhase.Platform> context) {
    }

    /**
     * Called for modules declared with {@link ModuleDescriptor#storageProvider()}
     * enabled. During initial startup (Stage 1 bootstrap), this runs before the
     * active {@link net.sabafly.mailbox.api.storage.DataStore} and
     * {@link net.sabafly.mailbox.api.MailBoxAPI} are initialized. If a storage
     * module was disabled at startup and is later enabled manually via
     * {@link ModuleManager#enable(String)}, this callback may also run after
     * {@link net.sabafly.mailbox.api.MailBoxAPI} has been initialized; any
     * {@link net.sabafly.mailbox.api.storage.DataStoreProvider} registered during
     * manual enable does not switch the currently active {@code DataStore}.
     * <p>
     * Use {@link ModulePhase.Bootstrap#registerDataStoreProvider} via
     * {@code context.phase()} during this callback to supply custom storage
     * backends.
     * <p>
     * Storage-provider modules ({@link ModuleDescriptor#storageProvider()} {@code == true})
     * transition directly to {@link ModuleState#ENABLED} via this method and do
     * not receive {@link #onLoad(ModuleContext)} or {@link #onEnable(ModuleContext)}
     * callbacks.
     *
     * @param context bootstrap-phase module context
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
     *
     * @param context runtime-phase module context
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
     *
     * @param context runtime-phase module context
     */
    default void onEnable(ModuleContext<ModulePhase.Runtime> context) {
    }

    /**
     * Called when the module is disabled (at shutdown or via
     * {@link ModuleManager#disable(String)}). Any event subscriptions
     * registered through {@link ModuleContext#events()} and any
     * {@link net.sabafly.mailbox.api.storage.DataStoreProvider} or runtime
     * extension registrations are automatically cleaned up after this method returns.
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
