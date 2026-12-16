package net.sabafly.mailbox.api.storage;

import org.jspecify.annotations.Nullable;

/**
 * Aggregate mail statistics for a player.
 */
public record PlayerMailStats(
        int totalMails,
        int unreadMails,
        long unclaimedAttachments,
        int pendingCodMails,
        @Nullable String latestSubject,
        @Nullable String latestSenderName) {

    public static final PlayerMailStats EMPTY = new PlayerMailStats(0, 0, 0L, 0, null, null);

    public int readMails() {
        return Math.max(0, totalMails - unreadMails);
    }
}
