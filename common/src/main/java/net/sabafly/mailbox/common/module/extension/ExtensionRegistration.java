package net.sabafly.mailbox.common.module.extension;

import org.jspecify.annotations.NullMarked;

/**
 * Handle returned when a module registers an extension point with
 * {@link ModuleExtensions}. Calling {@link #unregister()} removes only the
 * specific registration represented by this handle.
 */
@NullMarked
@FunctionalInterface
public interface ExtensionRegistration extends AutoCloseable {

    ExtensionRegistration NO_OP = () -> {
    };

    void unregister();

    @Override
    default void close() {
        unregister();
    }
}
