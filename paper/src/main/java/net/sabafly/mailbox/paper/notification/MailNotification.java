package net.sabafly.mailbox.paper.notification;

import org.jspecify.annotations.NullMarked;

import java.util.Objects;

/**
 * Immutable notification payload dispatched to registered
 * {@link NotificationChannel} implementations.
 *
 * @param kind         category of the notification
 * @param count        positive item count associated with the notification
 * @param loginSummary {@code true} when sent as part of a player's login summary
 */
@NullMarked
public record MailNotification(NotificationKind kind, long count, boolean loginSummary) {

    public MailNotification {
        Objects.requireNonNull(kind, "kind");
        if (count <= 0) {
            throw new IllegalArgumentException("count must be positive: " + count);
        }
    }
}
