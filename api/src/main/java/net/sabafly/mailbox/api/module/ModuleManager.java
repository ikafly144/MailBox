package net.sabafly.mailbox.api.module;

import java.util.Collection;
import java.util.Optional;

/**
 * Manages discovery, registration, and lifecycle transitions of MailBox
 * modules.
 */
public interface ModuleManager {

    /**
     * @return an unmodifiable snapshot collection of all known module
     *         containers at the time of invocation
     */
    Collection<ModuleContainer> all();

    /**
     * Looks up a module container by its unique identifier.
     */
    Optional<ModuleContainer> find(String id);

    /**
     * @return {@code true} if a module with {@code id} exists and is currently
     *         in {@link ModuleState#ENABLED}
     */
    boolean isEnabled(String id);

    /**
     * Programmatically registers an external module (for example from another
     * Paper plugin or Fabric mod).
     * <p>
     * Runs {@link MailBoxModule#onLoad(ModuleContext)} once all required
     * dependencies are loaded, and unless disabled by configuration or missing
     * enabled required dependencies, immediately runs
     * {@link MailBoxModule#onEnable(ModuleContext)}.
     *
     * @param descriptor module metadata
     * @param module     module implementation instance
     * @return registered container
     * @throws IllegalArgumentException if a module with the same ID is already
     *                                  registered or does not support the
     *                                  current platform
     * @throws IllegalStateException    if the manager is shutting down
     */
    ModuleContainer register(ModuleDescriptor descriptor, MailBoxModule module);

    /**
     * Enables a loaded or disabled module and persists its enabled state.
     *
     * @param id module identifier
     * @return {@code true} if the module transitioned to
     *         {@link ModuleState#ENABLED}, or {@code false} if it was already
     *         enabled
     * @throws IllegalArgumentException if no module with {@code id} exists
     * @throws IllegalStateException    if required dependencies are not
     *                                  enabled, the module failed to load,
     *                                  {@link MailBoxModule#onEnable(ModuleContext)}
     *                                  failed, persistence failed, or the
     *                                  manager is shutting down
     */
    boolean enable(String id);

    /**
     * Disables an enabled module, cleans up its scoped event subscriptions, and
     * persists its disabled state.
     *
     * @param id module identifier
     * @return {@code true} if the module transitioned to
     *         {@link ModuleState#DISABLED}, or {@code false} if it was already
     *         disabled
     * @throws IllegalArgumentException if no module with {@code id} exists
     * @throws IllegalStateException    if another currently enabled module
     *                                  depends on {@code id} or persistence
     *                                  failed
     */
    boolean disable(String id);

    /**
     * Invokes {@link MailBoxModule#onReload()} on all currently enabled
     * modules.
     */
    void reloadAll();
}
