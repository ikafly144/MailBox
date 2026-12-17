package net.sabafly.mailbox.api.model;

/**
 * Lifecycle status of a registered {@link MailUser}.
 */
public enum UserStatus {

    /**
     * Normal operational state; the user can send, receive, and access their mailbox.
     */
    ACTIVE,

    /**
     * Temporarily disabled state; sending, receiving, inbox access, notifications,
     * and automated deliveries are suspended while existing mailbox data is retained.
     */
    DISABLED
}
