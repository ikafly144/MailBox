package net.sabafly.mailbox.api.storage;

/**
 * Aggregate counts shown to a player upon login.
 */
public record LoginNotificationSummary(int unreadMails, long unclaimedAttachments, long pendingCodMails) {

    public static final LoginNotificationSummary EMPTY = new LoginNotificationSummary(0, 0L, 0L);
}
