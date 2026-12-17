package net.sabafly.mailbox.api.service;

import java.util.UUID;

/**
 * Extension point for modules that provide an interactive or custom player
 * registration flow when an unregistered player accesses MailBox (for example,
 * via {@code /mail} or {@code /mail register}).
 *
 * <p>Handlers are registered via
 * {@link net.sabafly.mailbox.api.module.ModulePhase.Runtime#registerPlayerRegistrationHandler}
 * and selected in descending {@link #priority()} order.
 */
public interface PlayerRegistrationHandler {

    /**
     * Selection priority; higher values take precedence over lower values.
     * Built-in handlers use {@code 0}.
     *
     * @return handler priority
     */
    default int priority() {
        return 0;
    }

    /**
     * @return {@code true} if this handler is currently able to handle registration flows
     */
    default boolean isAvailable() {
        return true;
    }

    /**
     * Launches a registration flow for an unregistered online player.
     *
     * @param playerId     UUID of the unregistered player
     * @param playerName   current username of the player
     * @param onRegistered callback to invoke after the player completes registration
     *                     (for example, to open their newly created inbox)
     * @return {@code true} if this handler accepted and started the registration flow;
     *         {@code false} to fall through to the next lower-priority handler
     */
    boolean openRegistration(UUID playerId, String playerName, Runnable onRegistered);
}
