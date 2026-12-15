package net.sabafly.mailbox.api.module;

/**
 * Entry point interface implemented by lightweight MailBox modules.
 * <p>
 * JAR-based modules must provide a public no-argument constructor and declare
 * their implementation class in {@code mailbox-module.json}.
 */
public interface MailBoxModule {

    /**
     * Called once after instantiation and required dependency resolution,
     * before {@link #onEnable(ModuleContext)}.
     * <p>
     * Register runtime event subscriptions in {@link #onEnable(ModuleContext)}
     * rather than here: if the module is kept disabled (by configuration or
     * disabled dependencies), any subscriptions registered during
     * {@code onLoad} are automatically unsubscribed and the load-time event
     * scope is closed.
     */
    default void onLoad(ModuleContext context) {
    }

    /**
     * Called when the module is enabled (at startup or via
     * {@link ModuleManager#enable(String)}).
     * <p>
     * Each enable transition receives a fresh scoped {@link ModuleContext#events()}
     * bus whose subscriptions are automatically unsubscribed and closed when
     * the module is disabled.
     */
    default void onEnable(ModuleContext context) {
    }

    /**
     * Called when the module is disabled (at shutdown or via
     * {@link ModuleManager#disable(String)}). Any event subscriptions
     * registered through {@link ModuleContext#events()} are automatically
     * unsubscribed and the event scope is closed after this method returns.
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
