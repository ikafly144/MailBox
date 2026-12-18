package net.sabafly.mailbox.paper.module.extension;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.mail.IAttachment;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Extension point for registering modular {@link AttachmentType} codecs and
 * runtime handlers.
 */
@NullMarked
public interface AttachmentHandler {

    /**
     * Returns the namespaced {@link AttachmentType} handled by this registration.
     */
    AttachmentType type();

    /**
     * Priority used when multiple handlers register for the same {@link #type()}.
     * Higher values take precedence.
     */
    default int priority() {
        return 0;
    }

    /**
     * Decodes a unified NBT payload into an {@link IAttachment}.
     */
    IAttachment<?, ?> deserializeNbt(
            UUID id,
            String name,
            boolean received,
            CompoundBinaryTag payload,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            ItemCodec codec);

    /**
     * Decodes a legacy non-NBT binary payload (for pre-migration database rows).
     */
    default IAttachment<?, ?> deserializeLegacy(
            UUID id,
            String name,
            boolean received,
            byte[] legacyData,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            ItemCodec codec) {
        throw new IllegalArgumentException(
                "Legacy binary payload is not supported for attachment type: " + type());
    }

}
