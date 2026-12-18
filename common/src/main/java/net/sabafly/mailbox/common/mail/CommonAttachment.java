package net.sabafly.mailbox.common.mail;

import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.AttachmentContent;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.AttachmentNbt;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.MailAttachment;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;

/**
 * Platform-independent internal attachment contract shared by {@code mailbox-common}
 * models, storage mappers, schedulers, and services.
 *
 * <p>Platform adapters (such as Paper's {@code IAttachment}) extend this interface
 * to supply platform-specific preview rendering, binary serialization, and player
 * requirement/delivery operations.</p>
 *
 * @param <C> content payload type
 */
@NullMarked
public interface CommonAttachment<C extends AttachmentContent<?>> extends MailAttachment<C> {

    UUID getId();

    AttachmentType getType();

    Component getName();

    String getPlainName();

    boolean opened();

    default boolean canOpen() {
        return !opened() && !isExpired();
    }

    void setOpened(boolean opened);

    @Nullable
    LocalDateTime getReceivedTime();

    void setReceivedTime(LocalDateTime receivedTime);

    boolean isTemplate();

    boolean isExpired();

    default boolean isUnknown() {
        return false;
    }

    /**
     * Returns the platform-independent display icon descriptor for this attachment.
     */
    default AttachmentIcon attachmentIcon() {
        return AttachmentIcon.fromNullable(icon());
    }

    /**
     * Serializes this attachment's content payload to storage bytes (default: GZIP NBT).
     */
    default byte[] serialize() {
        return AttachmentNbt.toGzipBytes(toNbt());
    }

    /**
     * Serializes this attachment's preview icon to GZIP NBT bytes if an explicit icon is set,
     * or returns {@code null} when using {@link AttachmentIcon.Default}.
     */
    default @Nullable byte[] serializePreviewBytes() {
        MailItem item = attachmentIcon().toMailItem();
        return item != null ? item.toGzipBytes() : null;
    }

    default CommonAttachment<C> withCurrency(CurrencyId currencyId) {
        return this;
    }

    @Override
    @Nullable
    Duration expireDuration();

    void setExpireDuration(@Nullable Duration expireDuration);

    default Optional<LocalDateTime> expireTime() {
        LocalDateTime receivedTime = getReceivedTime();
        Duration expireDuration = expireDuration();
        if (receivedTime == null || expireDuration == null || isTemplate()) {
            return Optional.empty();
        }
        return Optional.of(receivedTime.plus(expireDuration));
    }

    /**
     * Creates a fresh non-template copy of this attachment for delivery.
     */
    default CommonAttachment<C> create() {
        return create(false);
    }

    /**
     * Creates a fresh non-template copy of this attachment for delivery with the given opened state.
     */
    CommonAttachment<C> create(boolean opened);

    /**
     * Creates a fresh template copy of this attachment.
     */
    CommonAttachment<C> createTemplateCopy();

    /**
     * Checks whether the specified online player meets any sender-side requirements
     * for attaching this item (e.g., having the item or sufficient funds).
     */
    boolean checkRequirement(UUID playerId);

    /**
     * Consumes sender-side requirements from the specified online player.
     */
    boolean consumeRequirement(UUID playerId);

    /**
     * Delivers this attachment to the specified online player.
     */
    void apply(UUID playerId);

    // ---- MailAttachment / Attachment API default mappings ----

    @Override
    default UUID id() {
        return getId();
    }

    @Override
    default AttachmentType type() {
        return getType();
    }

    @Override
    default String name() {
        return getPlainName();
    }

    @Override
    default Component displayName() {
        return getName();
    }

    @Override
    default boolean claimed() {
        return opened();
    }

    @Override
    default boolean expired() {
        return isExpired();
    }

    @Override
    default boolean canClaim() {
        return canOpen();
    }

    @Override
    @Nullable
    default Instant receivedAt() {
        LocalDateTime time = getReceivedTime();
        return time == null ? null : time.atZone(ZoneId.systemDefault()).toInstant();
    }

    @Override
    @Nullable
    default Instant expiresAt() {
        return expireTime()
                .map(t -> t.atZone(ZoneId.systemDefault()).toInstant())
                .orElse(null);
    }
}
