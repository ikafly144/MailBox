package net.sabafly.mailbox.paper.notification;

import net.kyori.adventure.util.TriState;
import org.bukkit.permissions.Permissible;
import org.jspecify.annotations.NullMarked;

import java.util.Locale;
import java.util.Objects;

/**
 * Evaluates per-channel notification permissions using Paper's {@link TriState}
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
     * Returns the permission node for a specific notification channel, e.g.
     * {@code mailbox.notification.channel.toast}.
     */
    public static String normalizeChannelId(String channelId) {
        Objects.requireNonNull(channelId, "channelId");
        String normalized = channelId.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || "*".equals(normalized)) {
            throw new IllegalArgumentException("Invalid notification channel id: '" + channelId + "'");
        }
        return normalized;
    }

    public static String permissionNode(String channelId) {
        return PREFIX + normalizeChannelId(channelId);
    }

    /**
     * Checks whether {@code subject} is permitted to use {@code channelId}.
     */
    public static boolean hasPermission(Permissible subject, String channelId) {
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(channelId, "channelId");

        TriState specific = subject.permissionValue(permissionNode(channelId));
        if (specific != null && specific != TriState.NOT_SET) {
            return specific == TriState.TRUE;
        }

        return subject.permissionValue(WILDCARD) == TriState.TRUE;
    }
}
