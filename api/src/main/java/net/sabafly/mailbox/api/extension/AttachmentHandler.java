package net.sabafly.mailbox.api.extension;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.MailItem;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Platform-independent extension contract for registering modular
 * {@link AttachmentType} codecs and claim handlers.
 */
public interface AttachmentHandler {

    /**
     * @return namespaced {@link AttachmentType} handled by this registration
     */
    AttachmentType type();

    /**
     * Priority used when multiple handlers register for the same {@link #type()}.
     * Higher values take precedence.
     *
     * @return handler priority
     */
    default int priority() {
        return 0;
    }

    /**
     * Decodes a unified NBT payload into an {@link Attachment}.
     *
     * @param id             attachment UUID
     * @param name           display name
     * @param received       whether already claimed
     * @param payload        serialized NBT payload
     * @param icon           optional preview icon
     * @param receivedTime   optional claim timestamp
     * @param expireDuration optional expiration duration
     * @return decoded attachment
     */
    Attachment<?> deserializeNbt(
            UUID id,
            String name,
            boolean received,
            CompoundBinaryTag payload,
            @Nullable MailItem icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration);

    /**
     * Decodes a legacy non-NBT binary payload (for pre-migration database rows).
     *
     * @param id             attachment UUID
     * @param name           display name
     * @param received       whether already claimed
     * @param legacyData     raw legacy bytes
     * @param icon           optional preview icon
     * @param receivedTime   optional claim timestamp
     * @param expireDuration optional expiration duration
     * @return decoded attachment
     */
    default Attachment<?> deserializeLegacy(
            UUID id,
            String name,
            boolean received,
            byte[] legacyData,
            @Nullable MailItem icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        throw new IllegalArgumentException(
                "Legacy binary payload is not supported for attachment type: " + type());
    }

    /**
     * Applies/grants the given attachment to a player when claimed.
     *
     * @param playerId   claiming player UUID
     * @param attachment attachment to apply
     * @return {@code true} if the attachment was successfully granted
     */
    default boolean claim(UUID playerId, Attachment<?> attachment) {
        return false;
    }
}
