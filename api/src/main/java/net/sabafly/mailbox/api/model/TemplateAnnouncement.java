package net.sabafly.mailbox.api.model;

import net.sabafly.mailbox.api.attachment.Attachment;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Represents a point-in-time broadcast announcement issued from a
 * {@link MailTemplate}.
 *
 * <p>The template's subject, content, sender, attachments, COD price, and
 * metadata are snapshotted when the announcement is issued so subsequent edits
 * or deletion of the source template do not affect deliveries to newly joined
 * players before {@link #endAt()}.
 */
public interface TemplateAnnouncement {

    UUID id();

    /**
     * @return UUID of the source template, or {@code null} if the template has
     *         since been deleted
     */
    @Nullable
    UUID templateId();

    String subject();

    String content();

    MailUser sender();

    List<Attachment<?>> attachments();

    double codPrice();

    MailMetadata metadata();

    LocalDateTime announcedAt();

    /**
     * @return cutoff time until which newly joining players also receive this
     *         announcement, or {@code null} for one-shot broadcasts only
     */
    @Nullable
    LocalDateTime endAt();

    /**
     * @return timestamp at which this announcement was manually stopped early,
     *         or {@code null} if not cancelled
     */
    @Nullable
    LocalDateTime cancelledAt();

    /**
     * @return total number of users to whom this announcement has been delivered
     */
    long deliveredCount();

    default boolean isCancelled() {
        return cancelledAt() != null;
    }

    /**
     * Returns whether newly joining players at {@code now} should receive this
     * announcement.
     */
    default boolean isActive(LocalDateTime now) {
        Objects.requireNonNull(now, "now");
        LocalDateTime end = endAt();
        return cancelledAt() == null && end != null && end.isAfter(now);
    }
}
