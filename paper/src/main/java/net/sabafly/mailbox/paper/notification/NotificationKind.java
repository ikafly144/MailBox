package net.sabafly.mailbox.paper.notification;

import org.jspecify.annotations.NullMarked;

/**
 * Categories of notifications emitted by MailBox.
 */
@NullMarked
public enum NotificationKind {
    NEW_MAIL,
    UNREAD_MAIL,
    UNRECEIVED_ATTACHMENT,
    PENDING_COD_MAIL
}
