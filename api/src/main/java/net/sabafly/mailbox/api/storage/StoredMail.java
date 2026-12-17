package net.sabafly.mailbox.api.storage;

import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailUser;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable storage representation of a persisted mail.
 */
public record StoredMail(
        UUID id,
        MailUser sender,
        MailUser receiver,
        String subject,
        String content,
        List<StoredAttachment> attachments,
        boolean read,
        LocalDateTime sentAt,
        double codPrice,
        CodStatus codStatus,
        @Nullable LocalDateTime codExpiresAt,
        @Nullable LocalDateTime codPaidAt,
        MailMetadata metadata) {

    public StoredMail {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(sender, "sender");
        Objects.requireNonNull(receiver, "receiver");
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(content, "content");
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
        Objects.requireNonNull(sentAt, "sentAt");
        Objects.requireNonNull(codStatus, "codStatus");
        metadata = metadata == null ? MailMetadata.empty() : metadata;
    }
}
