package net.sabafly.mailbox.api.module;

/**
 * Entry point interface implemented by lightweight MailBox modules.
 * <p>
 * JAR-based modules must provide a public no-argument constructor and declare
 * their implementation class in {@code mailbox-module.json}.
 */
public interface MailBoxModule {

    /**
     * Called once after instantiation and dependency resolution, before
     * {@link #onEnable(ModuleContext)}.
     */
    default void onLoad(ModuleContext context) {
    }

    /**
     * Called when the module is enabled (at startup or via
     * {@link ModuleManager#enable(String)}).
     */
    default void onEnable(ModuleContext context) {
    }

    /**
     * Called when the module is disabled (at shutdown or via
     * {@link ModuleManager#disable(String)}). Any event subscriptions
     * registered through {@link ModuleContext#events()} are automatically
     * unsubscribed after this method returns.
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
