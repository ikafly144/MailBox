package net.sabafly.mailbox.api;

import org.bukkit.Bukkit;

import java.util.Optional;

/**
 * Static provider for accessing the active {@link MailBoxAPI} registered with
 * Bukkit's ServicesManager.
 */
public final class MailBoxProvider {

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
        var services = Bukkit.getServicesManager();
        return Optional.ofNullable(services.load(MailBoxAPI.class));
    }
}
