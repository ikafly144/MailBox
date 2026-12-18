package net.sabafly.mailbox.common.mail.attachments;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.AttachmentNbt;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.NbtAttachmentContent;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * Platform-independent lossless fallback attachment used when no {@code AttachmentHandler}
 * is registered for a given {@link AttachmentType} (or when decoding fails).
 */
@NullMarked
public final class CommonUnknownAttachment extends BaseCommonAttachment<CommonUnknownAttachment, NbtAttachmentContent> {

    public static final AttachmentIcon DEFAULT_ICON = AttachmentIcon.of(Key.key("minecraft:barrier"));

    private final byte[] rawBytes;
    private final CompoundBinaryTag nbtPayload;
    private final NbtAttachmentContent content;
    private final boolean nbtBacked;

    public CommonUnknownAttachment(
            UUID id,
            String name,
            AttachmentType type,
            boolean received,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            byte[] rawBytes,
            CompoundBinaryTag nbtPayload) {
        this(id, name, type, received, icon, receivedTime, expireDuration, rawBytes, nbtPayload, false);
    }

    private CommonUnknownAttachment(
            UUID id,
            String name,
            AttachmentType type,
            boolean received,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration,
            byte[] rawBytes,
            CompoundBinaryTag nbtPayload,
            boolean nbtBacked) {
        super(id, name, type, received, icon, receivedTime, expireDuration);
        this.rawBytes = Objects.requireNonNull(rawBytes, "rawBytes").clone();
        this.nbtPayload = Objects.requireNonNull(nbtPayload, "nbtPayload");
        this.content = new NbtAttachmentContent(type, this.nbtPayload);
        this.nbtBacked = nbtBacked;
    }

    public static CommonUnknownAttachment fromRawBytes(
            UUID id,
            String name,
            AttachmentType type,
            boolean received,
            byte[] rawBytes,
            AttachmentIcon icon,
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
        return new CommonUnknownAttachment(
                id, name, type, received, icon, receivedTime, expireDuration, rawBytes, decoded, false);
    }

    public static CommonUnknownAttachment fromNbt(
            UUID id,
            String name,
            AttachmentType type,
            boolean received,
            CompoundBinaryTag nbtPayload,
            AttachmentIcon icon,
            @Nullable LocalDateTime receivedTime,
            @Nullable Duration expireDuration) {
        byte[] encoded = AttachmentNbt.toGzipBytes(nbtPayload);
        return new CommonUnknownAttachment(
                id, name, type, received, icon, receivedTime, expireDuration, encoded, nbtPayload, true);
    }

    public byte[] rawBytes() {
        return rawBytes.clone();
    }

    public boolean isNbtBacked() {
        return nbtBacked;
    }

    @Override
    public boolean isUnknown() {
        return true;
    }

    @Override
    public boolean canOpen() {
        return false;
    }

    @Override
    public boolean checkRequirement(UUID playerId) {
        return false;
    }

    @Override
    public boolean consumeRequirement(UUID playerId) {
        return false;
    }

    @Override
    public void apply(UUID playerId) {
        throw new UnsupportedOperationException(
                "Cannot claim unsupported attachment of type '" + getType() + "'");
    }

    @Override
    public NbtAttachmentContent content() {
        return content;
    }

    @Override
    public Component format() {
        return getName();
    }

    @Override
    public CompoundBinaryTag toNbt() {
        return nbtPayload;
    }

    @Override
    public byte[] serialize() {
        return rawBytes.clone();
    }

    @Override
    public CommonUnknownAttachment create(boolean opened) {
        return new CommonUnknownAttachment(
                UUID.randomUUID(),
                getPlainName(),
                getType(),
                opened,
                attachmentIcon(),
                LocalDateTime.now(),
                expireDuration(),
                rawBytes,
                nbtPayload,
                nbtBacked);
    }

    @Override
    public CommonUnknownAttachment createTemplateCopy() {
        return new CommonUnknownAttachment(
                UUID.randomUUID(),
                getPlainName(),
                getType(),
                false,
                attachmentIcon(),
                null,
                expireDuration(),
                rawBytes,
                nbtPayload,
                nbtBacked);
    }

    public static final class Builder extends BaseBuilder<NbtAttachmentContent> {

        private final AttachmentType type;
        private final CompoundBinaryTag payload;

        private Builder(AttachmentType type, CompoundBinaryTag payload) {
            super(type.asString(), DEFAULT_ICON, defaultExpiration(null));
            this.type = Objects.requireNonNull(type, "type");
            this.payload = Objects.requireNonNull(payload, "payload");
        }

        public static Builder of(AttachmentType type, CompoundBinaryTag payload) {
            return new Builder(type, payload);
        }

        @Override
        public Attachment<NbtAttachmentContent> build() {
            return CommonUnknownAttachment.fromNbt(
                    UUID.randomUUID(),
                    name,
                    type,
                    false,
                    payload,
                    icon,
                    null,
                    expireDuration);
        }
    }
}
