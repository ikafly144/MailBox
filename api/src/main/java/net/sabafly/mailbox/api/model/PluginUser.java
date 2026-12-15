package net.sabafly.mailbox.api.model;

import net.kyori.adventure.key.Namespaced;

/**
 * Represents a virtual mail user owned by an external plugin or mod.
 */
public non-sealed interface PluginUser extends MailUser, Namespaced {

    /**
     * @return the owning plugin or mod identifier (normalized namespace)
     */
    default String pluginId() {
        return namespace();
    }
}
