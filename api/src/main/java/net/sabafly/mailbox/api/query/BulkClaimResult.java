package net.sabafly.mailbox.api.query;

/**
 * Summary of claiming attachments across one or more mails.
 */
public record BulkClaimResult(
        int mailsAffected,
        int attachmentsClaimed,
        int attachmentsSkipped
) {

    public static BulkClaimResult empty() {
        return new BulkClaimResult(0, 0, 0);
    }
}
