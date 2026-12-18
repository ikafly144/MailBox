package net.sabafly.mailbox.api.extension;

import java.util.UUID;

/**
 * Platform-independent placeholder resolver abstraction. Multiple resolvers
 * may be registered and are executed in descending {@link #priority()} order as
 * a pipeline.
 */
public interface PlaceholderResolver {

    /**
     * @return unique identifier for this resolver (e.g. {@code "placeholderapi"})
     */
    String id();

    /**
     * @return execution priority (higher runs earlier in the pipeline)
     */
    default int priority() {
        return 0;
    }

    /**
     * @return {@code true} if this resolver is currently available
     */
    default boolean isAvailable() {
        return true;
    }

    /**
     * Resolves placeholders in {@code text} for the player identified by {@code playerId}.
     *
     * @param playerId player UUID
     * @param text     input string containing placeholders
     * @return resolved text
     */
    String resolve(UUID playerId, String text);
}
