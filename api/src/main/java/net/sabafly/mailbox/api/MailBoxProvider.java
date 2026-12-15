package net.sabafly.mailbox.api;

import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Platform-independent static provider for accessing the active
 * {@link MailBoxAPI} instance registered by the host platform implementation
 * (e.g. Paper, Fabric).
 */
public final class MailBoxProvider {

    private static final AtomicReference<@Nullable MailBoxAPI> INSTANCE = new AtomicReference<>();

    private MailBoxProvider() {
    }

    /**
     * Returns the registered {@link MailBoxAPI} instance.
     *
     * @return the active MailBox API
     * @throws IllegalStateException if MailBox is not loaded or has not registered
     *                               its API yet
     */
    public static MailBoxAPI get() {
        return getOptional().orElseThrow(() -> new IllegalStateException("MailBoxAPI is not registered"));
    }

    /**
     * Returns an {@link Optional} containing the registered {@link MailBoxAPI} if
     * available.
     *
     * @return optional API instance
     */
    public static Optional<MailBoxAPI> getOptional() {
        return Optional.ofNullable(INSTANCE.get());
    }

    /**
     * Registers the active {@link MailBoxAPI} implementation. Intended for
     * MailBox platform entry points.
     *
     * @param api active API instance
     */
    public static void register(MailBoxAPI api) {
        INSTANCE.set(Objects.requireNonNull(api, "api"));
    }

    /**
     * Unregisters the active {@link MailBoxAPI} implementation. Intended for
     * MailBox platform shutdown hooks.
     */
    public static void unregister() {
        INSTANCE.set(null);
    }

    /**
     * Unregisters the active {@link MailBoxAPI} only if it matches the given
     * instance.
     */
    public static void unregister(MailBoxAPI expected) {
        INSTANCE.compareAndSet(Objects.requireNonNull(expected, "expected"), null);
    }
}
