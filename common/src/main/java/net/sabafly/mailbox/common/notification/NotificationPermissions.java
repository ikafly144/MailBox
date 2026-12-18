package net.sabafly.mailbox.common.notification;

import net.kyori.adventure.util.TriState;
import org.jspecify.annotations.NullMarked;

import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;

/**
 * Evaluates per-channel notification permissions using Adventure's {@link TriState}
 * precedence:
 * <ol>
 *   <li>{@code mailbox.notification.channel.<id>}</li>
 *   <li>{@code mailbox.notification.channel.*} (registered default {@code true})</li>
 * </ol>
 * An explicit {@link TriState#FALSE} on a specific channel overrides the wildcard
 * grant, and an explicit {@link TriState#TRUE} overrides a wildcard denial.
 */
@NullMarked
public final class NotificationPermissions {

    public static final String PREFIX = "mailbox.notification.channel.";
    public static final String WILDCARD = PREFIX + "*";

    private NotificationPermissions() {
    }

    /**
     * Normalizes and validates a notification channel identifier.
     */
    public static String normalizeChannelId(String channelId) {
        Objects.requireNonNull(channelId, "channelId");
        String normalized = channelId.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || "*".equals(normalized)) {
            throw new IllegalArgumentException("Invalid notification channel id: '" + channelId + "'");
        }
        return normalized;
    }

    /**
     * Returns the permission node for a specific notification channel, e.g.
     * {@code mailbox.notification.channel.toast}.
     */
    public static String permissionNode(String channelId) {
        return PREFIX + normalizeChannelId(channelId);
    }

    /**
     * Checks whether the subject represented by {@code permissionLookup} is
     * permitted to use {@code channelId}.
     */
    public static boolean hasPermission(
            Function<String, TriState> permissionLookup,
            String channelId) {
        Objects.requireNonNull(permissionLookup, "permissionLookup");
        Objects.requireNonNull(channelId, "channelId");

        TriState specific = permissionLookup.apply(permissionNode(channelId));
        if (specific != null && specific != TriState.NOT_SET) {
            return specific == TriState.TRUE;
        }

        return permissionLookup.apply(WILDCARD) == TriState.TRUE;
    }
}
