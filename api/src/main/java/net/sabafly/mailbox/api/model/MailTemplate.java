package net.sabafly.mailbox.api.model;

import net.sabafly.mailbox.api.attachment.Attachment;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Represents a reusable mail template (optionally auto-scheduled).
 */
public interface MailTemplate {

    UUID id();

    String subject();

    String content();

    MailUser sender();

    List<Attachment<?>> attachments();

    boolean autoSend();

    @Nullable
    LocalDateTime startTime();

    @Nullable
    LocalDateTime endTime();

    @Nullable
    Duration interval();

    @Nullable
    String permission();

    default double codPrice() {
        return 0.0;
    }

    /**
     * @return immutable custom metadata configured on this template
     */
    default MailMetadata metadata() {
        return MailMetadata.empty();
    }
}
