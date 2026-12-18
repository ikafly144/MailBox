package net.sabafly.mailbox.api.storage;

import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * Lightweight projection of an active auto-send mail template used for
 * periodic schedule evaluation without loading template bodies, metadata,
 * sender payloads, or attachment blobs.
 */
public record AutoSendTemplateHeader(
        UUID id,
        UUID senderId,
        boolean senderActive,
        @Nullable LocalDateTime startTime,
        @Nullable LocalDateTime endTime,
        @Nullable Duration interval,
        @Nullable String permission,
        double codPrice,
        boolean hasAttachments,
        boolean hasCurrencyAttachment) {

    public AutoSendTemplateHeader {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(senderId, "senderId");
    }

    /**
     * Computes the current delivery interval slot index at {@code now}, matching
     * the scheduler's interval slot calculation.
     *
     * @param now current timestamp
     * @return interval slot index, or {@code 0} for one-shot templates
     */
    public long intervalCount(LocalDateTime now) {
        Objects.requireNonNull(now, "now");
        if (this.interval == null || this.startTime == null) {
            return 0L;
        }
        return Duration.between(this.startTime, now).dividedBy(this.interval);
    }
}
