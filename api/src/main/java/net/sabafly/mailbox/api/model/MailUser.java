package net.sabafly.mailbox.api.model;

import com.google.common.base.Preconditions;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.key.KeyPattern;
import net.kyori.adventure.key.Keyed;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.Locale;
import java.util.UUID;

/**
 * Represents an entity that can send or receive mails.
 */
public sealed interface MailUser extends Keyed permits PlayerUser, PluginUser, SystemUser {

    /**
     * @return unique user identifier
     */
    UUID id();

    /**
     * @return human-readable display name
     */
    String name();

    /**
     * @return optional texture URI used for rendering this user's head icon
     */
    @Nullable
    URI skinUrl();

    /**
     * Sanitizes an arbitrary display name into a valid Adventure key value.
     *
     * @param name raw user name
     * @return sanitized lowercase key value
     */
    @SuppressWarnings("PatternValidation")
    static @KeyPattern.Value String sanitizeName(String name) {
        final var sanitized = name.replaceAll("[^a-zA-Z0-9_]", "_").toLowerCase(Locale.ROOT);
        Preconditions.checkArgument(!sanitized.isEmpty() && Key.parseableValue(sanitized),
                "Generated key value does not match pattern: " + sanitized);
        return sanitized;
    }
}
