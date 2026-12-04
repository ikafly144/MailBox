package net.sabafly.mailbox.api.model;

import net.kyori.adventure.key.Namespaced;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

/**
 * Represents a virtual mail user owned by an external plugin.
 */
public non-sealed interface PluginUser extends MailUser, Namespaced {

    /**
     * @return the owning plugin if currently loaded on the server, or {@code null}
     *         if offline/unloaded
     */
    @Nullable
    Plugin plugin();
}
