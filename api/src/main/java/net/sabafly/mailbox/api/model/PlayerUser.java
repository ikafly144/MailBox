package net.sabafly.mailbox.api.model;

import org.bukkit.OfflinePlayer;

/**
 * Represents a Minecraft player mail user.
 */
public non-sealed interface PlayerUser extends MailUser {

    /**
     * @return the underlying Bukkit offline player
     */
    OfflinePlayer player();
}
