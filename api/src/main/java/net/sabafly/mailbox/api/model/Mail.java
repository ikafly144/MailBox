package net.sabafly.mailbox.api.model;

import net.sabafly.mailbox.api.attachment.MailAttachment;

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
     * @return {@code true} if at least one attachment has not been claimed and is not expired
     */
    default boolean hasUnclaimedAttachments() {
        return attachments().stream().anyMatch(attachment -> !attachment.claimed() && !attachment.expired());
    }

    /**
     * @return count of attachments that have not been claimed and are not expired
     */
    default long unclaimedAttachmentCount() {
        return attachments().stream().filter(attachment -> !attachment.claimed() && !attachment.expired()).count();
    }
}
