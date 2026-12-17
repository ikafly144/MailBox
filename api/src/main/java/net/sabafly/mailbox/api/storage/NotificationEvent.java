package net.sabafly.mailbox.api.storage;

import java.util.Objects;
import java.util.UUID;

/**
 * Push notification event emitted by a {@link NotificationStore} when a player's
 * mailbox state changes on a remote or master node.
 *
 * @param recipientId  UUID of the affected recipient player
 * @param type         classification of the mailbox event
 * @param newMailCount number of newly delivered mails for {@link NotificationEventType#NEW_MAIL}
 *                     events ({@code >= 0}); typically {@code 0} for non-delivery updates
 */
public record NotificationEvent(
        UUID recipientId,
        NotificationEventType type,
        int newMailCount) {

    public NotificationEvent {
        Objects.requireNonNull(recipientId, "recipientId");
        Objects.requireNonNull(type, "type");
        if (newMailCount < 0) {
            throw new IllegalArgumentException("newMailCount must be >= 0: " + newMailCount);
        }
    }

    /**
     * Creates a {@link NotificationEventType#NEW_MAIL} event.
     *
     * @param recipientId  UUID of the recipient player
     * @param newMailCount number of newly delivered mails (must be {@code > 0})
     * @return a new-mail notification event
     */
    public static NotificationEvent newMail(UUID recipientId, int newMailCount) {
        if (newMailCount <= 0) {
            throw new IllegalArgumentException("newMailCount must be > 0 for NEW_MAIL: " + newMailCount);
        }
        return new NotificationEvent(recipientId, NotificationEventType.NEW_MAIL, newMailCount);
    }

    /**
     * Creates a {@link NotificationEventType#COD_UPDATED} event.
     *
     * @param recipientId UUID of the affected player
     * @return a COD-updated notification event
     */
    public static NotificationEvent codUpdated(UUID recipientId) {
        return new NotificationEvent(recipientId, NotificationEventType.COD_UPDATED, 0);
    }

    /**
     * Creates a {@link NotificationEventType#MAIL_UPDATED} event.
     *
     * @param recipientId UUID of the affected player
     * @return a mail-updated notification event
     */
    public static NotificationEvent mailUpdated(UUID recipientId) {
        return new NotificationEvent(recipientId, NotificationEventType.MAIL_UPDATED, 0);
    }
}
