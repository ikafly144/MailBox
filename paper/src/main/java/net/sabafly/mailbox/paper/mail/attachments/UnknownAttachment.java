package net.sabafly.mailbox.paper.mail.attachments;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentNbt;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.NbtAttachmentContent;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * Lossless fallback attachment used when no {@code AttachmentHandler} is
 * registered for a given {@link AttachmentType} (or when decoding fails).
 * <p>
 * Preserves the original raw bytes / NBT payload and metadata intact without
 * modification so the attachment can be stored, forwarded, and re-serialized
 * without corruption, while preventing claim/apply execution.
 */
@NullMarked
public final class UnknownAttachment extends BaseAttachment<UnknownAttachment, NbtAttachmentContent> {

    private final byte[] rawBytes;
    private final CompoundBinaryTag nbtPayload;
    private final NbtAttachmentContent content;
    private final boolean nbtBacked;

    public UnknownAttachment(
            UUID id,
            String name,
            AttachmentType type,
            boolean received,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            byte[] rawBytes,
            CompoundBinaryTag nbtPayload) {
        this(id, name, type, received, previewItem, receivedTime, expireDuration, rawBytes, nbtPayload, false);
    }

    private UnknownAttachment(
            UUID id,
            String name,
            AttachmentType type,
            boolean received,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            byte[] rawBytes,
            CompoundBinaryTag nbtPayload,
            boolean nbtBacked) {
        super(id, name, type, received, previewItem, receivedTime, expireDuration);
        this.rawBytes = Objects.requireNonNull(rawBytes, "rawBytes").clone();
        this.nbtPayload = Objects.requireNonNull(nbtPayload, "nbtPayload");
        this.content = new NbtAttachmentContent(type, this.nbtPayload);
        this.nbtBacked = nbtBacked;
    }

    public static UnknownAttachment fromRawBytes(
            UUID id,
            String name,
            AttachmentType type,
            boolean received,
            byte[] rawBytes,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        CompoundBinaryTag decoded = CompoundBinaryTag.empty();
        if (AttachmentNbt.looksLikeGzip(rawBytes)) {
            try {
                decoded = AttachmentNbt.fromGzipBytes(rawBytes);
            } catch (IllegalArgumentException ignored) {
                // Keep rawBytes intact even if malformed GZIP
            }
        }
        return new UnknownAttachment(
                id, name, type, received, previewItem, receivedTime, expireDuration, rawBytes, decoded, false);
    }

    public static UnknownAttachment fromNbt(
            UUID id,
            String name,
            AttachmentType type,
            boolean received,
            CompoundBinaryTag nbtPayload,
            ItemStack previewItem,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        byte[] encoded = AttachmentNbt.toGzipBytes(nbtPayload);
        return new UnknownAttachment(
                id, name, type, received, previewItem, receivedTime, expireDuration, encoded, nbtPayload, true);
    }

    public boolean isNbtBacked() {
        return nbtBacked;
    }

    @Override
    public Component format() {
        return Component.text(getType().asString() + ": ").append(getName());
    }

    @Override
    public NbtAttachmentContent content() {
        return content;
    }

    @Override
    public CompoundBinaryTag toNbt() {
        return nbtPayload;
    }

    @Override
    public boolean canOpen() {
        return false;
    }

    @Override
    public void apply(Player player) {
        throw new UnsupportedOperationException("Unsupported attachment type: " + getType().asString());
    }

    @Override
    public boolean checkRequirement(Player player) {
        return false;
    }

    @Override
    public boolean consumeRequirement(Player player) {
        return false;
    }

    @Override
    public byte[] serialize() {
        return rawBytes.clone();
    }

    @Override
    public byte[] serialize(ItemCodec codec) {
        return rawBytes.clone();
    }

    @Override
    public UnknownAttachment create(boolean opened) {
        return new UnknownAttachment(
                UUID.randomUUID(),
                getPlainName(),
                getType(),
                opened,
                getPreviewItem().clone(),
                LocalDateTime.now(),
                defaultExpiration(expireDuration()),
                rawBytes.clone(),
                nbtPayload,
                nbtBacked);
    }

    @Override
    public boolean isUnknown() {
        return true;
    }

    @Override
    public UnknownAttachment createTemplateCopy() {
        return new UnknownAttachment(
                UUID.randomUUID(),
                getPlainName(),
                getType(),
                false,
                getPreviewItem().clone(),
                null,
                expireDuration(),
                rawBytes.clone(),
                nbtPayload,
                nbtBacked);
    }

    @SuppressWarnings("UnstableApiUsage")
    public static final class Builder extends BaseBuilder<NbtAttachmentContent> {

        private final AttachmentType type;
        private final CompoundBinaryTag payload;

        public static Builder of(AttachmentType type, CompoundBinaryTag payload) {
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(payload, "payload");
            return new Builder(type.asString(), ItemType.BARRIER.createItemStack(), null, type, payload);
        }

        private Builder(
                String name,
                ItemStack icon,
                @Nullable Duration expireDuration,
                AttachmentType type,
                CompoundBinaryTag payload) {
            super(name, icon, expireDuration);
            this.type = type;
            this.payload = payload;
        }

        @Override
        public Attachment<NbtAttachmentContent> build() {
            return UnknownAttachment.fromNbt(
                    UUID.randomUUID(), name, type, false, payload, icon.clone(), null, expireDuration);
        }
    }
}
