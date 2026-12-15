package net.sabafly.mailbox.api.model;

import java.util.UUID;

/**
 * Represents a Minecraft player mail user identified by UUID and last known
 * username.
 */
public non-sealed interface PlayerUser extends MailUser {

    /**
     * @return the player's unique UUID (identical to {@link #id()})
     */
    default UUID playerId() {
        return id();
    }
}
