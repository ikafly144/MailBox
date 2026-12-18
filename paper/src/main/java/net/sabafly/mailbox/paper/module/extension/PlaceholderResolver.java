package net.sabafly.mailbox.paper.module.extension;

import org.bukkit.OfflinePlayer;
import org.jspecify.annotations.NullMarked;

/**
 * Placeholder resolver abstraction. Multiple resolvers may be registered and
 * are executed in descending {@link #priority()} order as a pipeline.
 */
@NullMarked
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
     * Resolves placeholders in {@code text} for {@code player}.
     */
    String resolve(OfflinePlayer player, String text);
}
