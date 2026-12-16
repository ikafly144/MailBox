package net.sabafly.mailbox.api.storage;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.sabafly.mailbox.api.attachment.AttachmentNbt;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable storage representation of a persisted mail or template attachment.
 *
 * <p>Structured attachments carry a GZIP-serializable {@link CompoundBinaryTag}
 * in {@link #nbtPayload()}. Pre-v2 or oversized legacy payloads that cannot be
 * decoded as standard attachment NBT are preserved losslessly in
 * {@link #rawPayload()}.
 */
public final class StoredAttachment {

    private final UUID id;
    private final AttachmentType type;
    private final String displayName;
    private final byte @Nullable [] previewItemBytes;
    private final @Nullable CompoundBinaryTag nbtPayload;
    private final byte @Nullable [] rawPayload;
    private final boolean received;
    private final @Nullable LocalDateTime receiveTime;
    private final @Nullable Duration expireDuration;

    public StoredAttachment(
            UUID id,
            AttachmentType type,
            @Nullable String displayName,
            byte @Nullable [] previewItemBytes,
            @Nullable CompoundBinaryTag nbtPayload,
            byte @Nullable [] rawPayload,
            boolean received,
            @Nullable LocalDateTime receiveTime,
            @Nullable Duration expireDuration) {
        this.id = Objects.requireNonNull(id, "id");
        this.type = Objects.requireNonNull(type, "type");
        this.displayName = displayName == null ? "" : displayName;
        this.previewItemBytes = previewItemBytes != null ? previewItemBytes.clone() : null;
        this.nbtPayload = nbtPayload;
        this.rawPayload = rawPayload != null ? rawPayload.clone() : null;
        this.received = received;
        this.receiveTime = receiveTime;
        this.expireDuration = expireDuration;
    }

    public static StoredAttachment ofNbt(
            UUID id,
            AttachmentType type,
            @Nullable String displayName,
            byte @Nullable [] previewItemBytes,
            CompoundBinaryTag nbtPayload,
            boolean received,
            @Nullable LocalDateTime receiveTime,
            @Nullable Duration expireDuration) {
        return new StoredAttachment(
                id,
                type,
                displayName,
                previewItemBytes,
                Objects.requireNonNull(nbtPayload, "nbtPayload"),
                null,
                received,
                receiveTime,
                expireDuration);
    }

    public static StoredAttachment fromRawBytes(
            UUID id,
            AttachmentType type,
            @Nullable String displayName,
            byte @Nullable [] previewItemBytes,
            byte @Nullable [] data,
            boolean received,
            @Nullable LocalDateTime receiveTime,
            @Nullable Duration expireDuration) {
        byte[] safeData = data == null ? new byte[0] : data;
        if (AttachmentNbt.looksLikeGzip(safeData)
                && !(type.equals(AttachmentType.CURRENCY) && safeData.length == 8)) {
            try {
                CompoundBinaryTag nbt = AttachmentNbt.fromGzipBytes(safeData);
                return new StoredAttachment(
                        id,
                        type,
                        displayName,
                        previewItemBytes,
                        nbt,
                        safeData,
                        received,
                        receiveTime,
                        expireDuration);
            } catch (IllegalArgumentException ignored) {
                // Preserve raw bytes losslessly for legacy/oversized payloads.
            }
        }
        return new StoredAttachment(
                id,
                type,
                displayName,
                previewItemBytes,
                null,
                safeData,
                received,
                receiveTime,
                expireDuration);
    }

    public UUID id() {
        return id;
    }

    public AttachmentType type() {
        return type;
    }

    public String displayName() {
        return displayName;
    }

    public byte @Nullable [] previewItemBytes() {
        return previewItemBytes != null ? previewItemBytes.clone() : null;
    }

    public @Nullable CompoundBinaryTag nbtPayload() {
        return nbtPayload;
    }

    public byte @Nullable [] rawPayload() {
        return rawPayload != null ? rawPayload.clone() : null;
    }

    /**
     * Returns the binary payload representation suitable for blob storage:
     * {@link #rawPayload()} if present, otherwise GZIP-encoded
     * {@link #nbtPayload()}, or an empty byte array if neither is set.
     */
    public byte[] toBlobBytes() {
        if (rawPayload != null) {
            return rawPayload.clone();
        }
        if (nbtPayload != null) {
            return AttachmentNbt.toGzipBytes(nbtPayload);
        }
        return new byte[0];
    }

    public boolean received() {
        return received;
    }

    public @Nullable LocalDateTime receiveTime() {
        return receiveTime;
    }

    public @Nullable Duration expireDuration() {
        return expireDuration;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof StoredAttachment that)) {
            return false;
        }
        return received == that.received
                && id.equals(that.id)
                && type.equals(that.type)
                && displayName.equals(that.displayName)
                && Arrays.equals(previewItemBytes, that.previewItemBytes)
                && Objects.equals(nbtPayload, that.nbtPayload)
                && Arrays.equals(rawPayload, that.rawPayload)
                && Objects.equals(receiveTime, that.receiveTime)
                && Objects.equals(expireDuration, that.expireDuration);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(id, type, displayName, nbtPayload, received, receiveTime, expireDuration);
        result = 31 * result + Arrays.hashCode(previewItemBytes);
        result = 31 * result + Arrays.hashCode(rawPayload);
        return result;
    }

    @Override
    public String toString() {
        return "StoredAttachment{"
                + "id=" + id
                + ", type=" + type
                + ", displayName='" + displayName + '\''
                + ", hasNbt=" + (nbtPayload != null)
                + ", rawBytes=" + (rawPayload != null ? rawPayload.length : 0)
                + ", received=" + received
                + ", receiveTime=" + receiveTime
                + ", expireDuration=" + expireDuration
                + '}';
    }
}
