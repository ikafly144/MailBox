package net.sabafly.mailbox.api.model;

import net.sabafly.mailbox.api.attachment.MailAttachment;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Represents a persisted mail delivered to a receiver's inbox.
 */
public interface Mail {

    UUID id();

    MailUser sender();

    MailUser receiver();

    String subject();

    String content();

    Instant sentAt();

    boolean read();

    List<MailAttachment<?>> attachments();

    /**
     * @return immutable metadata attached to this mail
     */
    default MailMetadata metadata() {
        return MailMetadata.empty();
    }

    default double codPrice() {
        return 0.0;
    }

    default CodStatus codStatus() {
        return CodStatus.NONE;
    }

    default @Nullable Instant codExpiresAt() {
        return null;
    }

    default @Nullable Instant codPaidAt() {
        return null;
    }

    default boolean isCod() {
        return codStatus() != CodStatus.NONE;
    }

    default boolean isCodPending() {
        return codStatus() == CodStatus.PENDING;
    }

    default boolean canClaimAttachments() {
        CodStatus status = codStatus();
        return status == CodStatus.NONE || status == CodStatus.PAID;
    }

    /**
     * @return {@code true} if attachments can currently be claimed and at least one
     *         is unclaimed and unexpired
     */
    default boolean hasUnclaimedAttachments() {
        if (!canClaimAttachments()) {
            return false;
        }
        return attachments().stream().anyMatch(attachment -> !attachment.claimed() && !attachment.expired());
    }

    /**
     * @return {@code true} if the mail allows claiming attachments and has at
     *         least one unclaimed attachment whose {@link MailAttachment#canClaim()} is {@code true}
     */
    default boolean hasClaimableAttachments() {
        if (!canClaimAttachments()) {
            return false;
        }
        return attachments().stream().anyMatch(attachment -> !attachment.claimed() && attachment.canClaim());
    }

    /**
     * @return count of attachments that can currently be claimed and are unclaimed
     *         and unexpired
     */
    default long unclaimedAttachmentCount() {
        if (!canClaimAttachments()) {
            return 0L;
        }
        return attachments().stream().filter(attachment -> !attachment.claimed() && !attachment.expired()).count();
    }
}
