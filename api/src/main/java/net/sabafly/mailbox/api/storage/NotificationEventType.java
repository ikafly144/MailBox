package net.sabafly.mailbox.api.storage;

/**
 * Classification of a push notification event delivered by a {@link NotificationStore}.
 */
public enum NotificationEventType {

    /**
     * One or more new mails were delivered to the recipient.
     */
    NEW_MAIL,

    /**
     * A COD mail state changed for the recipient (paid, rejected, or expired).
     */
    COD_UPDATED,

    /**
     * General mailbox state changed for the recipient (read, deleted, metadata updated, etc.).
     */
    MAIL_UPDATED
}
