package net.sabafly.mailbox.api.attachment;

import net.kyori.adventure.nbt.CompoundBinaryTag;

import java.util.Objects;

/**
 * Generic platform-independent attachment payload backed by an immutable
 * {@link CompoundBinaryTag}.
 * <p>
 * Used both for custom module-defined attachment types and as a lossless
 * representation when a node does not have the type's handler installed.
 */
public record NbtAttachmentContent(AttachmentType type, CompoundBinaryTag value)
        implements AttachmentContent<CompoundBinaryTag> {

    public NbtAttachmentContent {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(value, "value");
        AttachmentNbt.validateReadable(value);
    }
}
