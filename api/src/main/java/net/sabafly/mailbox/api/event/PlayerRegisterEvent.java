package net.sabafly.mailbox.api.event;

import net.kyori.adventure.key.Key;

import java.util.Objects;
import java.util.UUID;

/**
 * Fired before a player is registered as a MailBox user.
 * Cancelling this event prevents registration.
 */
public class PlayerRegisterEvent implements CancellableEvent {

    /**
     * Origin that triggered player registration.
     */
    public enum Source {
        /**
         * Triggered automatically when the player joined the server.
         */
        AUTO_JOIN,

        /**
         * Triggered explicitly via {@link net.sabafly.mailbox.api.service.UserService#registerPlayer}
         * or a registration flow module.
         */
        API
    }

    private final UUID playerId;
    private final String name;
    private final Key address;
    private final Source source;
    private boolean cancelled;

    public PlayerRegisterEvent(UUID playerId, String name, Key address, Source source) {
        this.playerId = Objects.requireNonNull(playerId, "playerId");
        this.name = Objects.requireNonNull(name, "name");
        this.address = Objects.requireNonNull(address, "address");
        this.source = Objects.requireNonNull(source, "source");
    }

    public UUID playerId() {
        return playerId;
    }

    public String name() {
        return name;
    }

    public Key address() {
        return address;
    }

    public Source source() {
        return source;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }
}
