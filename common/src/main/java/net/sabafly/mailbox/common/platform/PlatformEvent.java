package net.sabafly.mailbox.common.platform;

import org.jspecify.annotations.NullMarked;

import java.util.Objects;
import java.util.UUID;

/**
 * Internal platform lifecycle events emitted by a host platform adapter (Paper,
 * Fabric, Velocity, etc.) into {@link net.sabafly.mailbox.common.MailBox#postPlatformEvent(PlatformEvent)}.
 */
@NullMarked
public sealed interface PlatformEvent permits PlatformEvent.PlayerJoin, PlatformEvent.PlayerQuit {

    /**
     * Emitted when a player joins the server.
     */
    record PlayerJoin(UUID playerId, String playerName) implements PlatformEvent {
        public PlayerJoin {
            Objects.requireNonNull(playerId, "playerId");
            Objects.requireNonNull(playerName, "playerName");
        }
    }

    /**
     * Emitted when a player disconnects from the server.
     */
    record PlayerQuit(UUID playerId) implements PlatformEvent {
        public PlayerQuit {
            Objects.requireNonNull(playerId, "playerId");
        }
    }
}
