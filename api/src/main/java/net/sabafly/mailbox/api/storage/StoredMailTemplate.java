package net.sabafly.mailbox.api.storage;

import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailUser;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable storage representation of a persisted mail template.
 */
public record StoredMailTemplate(
        UUID id,
        String subject,
        String content,
        List<StoredAttachment> attachments,
        boolean autoSend,
        MailUser sender,
        @Nullable LocalDateTime startTime,
        @Nullable LocalDateTime endTime,
        @Nullable Duration interval,
        @Nullable String permission,
        double codPrice,
        MailMetadata metadata) {

    public StoredMailTemplate {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(content, "content");
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
        Objects.requireNonNull(sender, "sender");
        metadata = metadata == null ? MailMetadata.empty() : metadata;
    }
}
