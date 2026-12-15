package net.sabafly.mailbox.api.module;

/**
 * Lifecycle state of a MailBox module.
 */
public enum ModuleState {
    /** Discovered from disk or registration, not yet loaded. */
    DISCOVERED,
    /** Instantiated and {@link MailBoxModule#onLoad(ModuleContext)} succeeded. */
    LOADED,
    /** Currently active after {@link MailBoxModule#onEnable(ModuleContext)}. */
    ENABLED,
    /** Loaded or previously enabled, currently disabled. */
    DISABLED,
    /** Failed to load, satisfy dependencies, or enable. */
    FAILED
}
