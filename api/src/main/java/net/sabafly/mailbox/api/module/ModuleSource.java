package net.sabafly.mailbox.api.module;

/**
 * Origin from which a MailBox module was registered.
 */
public enum ModuleSource {
    /** Built-in module shipped with MailBox itself. */
    BUILTIN,
    /** External module JAR loaded from the modules directory. */
    JAR,
    /** Module registered programmatically via {@link ModuleManager#register}. */
    API
}
