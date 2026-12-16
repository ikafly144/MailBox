package net.sabafly.mailbox.api.attachment;

import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.CompoundBinaryTag;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;

/**
 * Utilities for encoding and decoding platform-independent attachment NBT
 * payloads using GZIP-compressed {@link CompoundBinaryTag} bytes.
 */
public final class AttachmentNbt {

    /**
     * Maximum uncompressed NBT payload size in bytes (256 KiB).
     */
    public static final long MAX_UNCOMPRESSED_BYTES = 262_144L;

    public static final String KEY_TYPE = "type";
    public static final String KEY_NAME = "name";
    public static final String KEY_ICON = "icon";
    public static final String KEY_PAYLOAD = "payload";
    public static final String KEY_CLAIMED = "claimed";
    public static final String KEY_RECEIVED_AT = "received_at";
    public static final String KEY_EXPIRE_SECONDS = "expire_seconds";

    private AttachmentNbt() {
    }

    /**
     * Returns {@code true} if {@code bytes} begins with the GZIP magic header
     * ({@code 0x1F 0x8B}).
     */
    public static boolean looksLikeGzip(byte[] bytes) {
        return bytes != null && bytes.length >= 2 && bytes[0] == (byte) 0x1F && bytes[1] == (byte) 0x8B;
    }

    /**
     * Validates that {@code tag} fits within {@link #MAX_UNCOMPRESSED_BYTES} and
     * Adventure's NBT reader limits.
     */
    public static void validateReadable(CompoundBinaryTag tag) {
        Objects.requireNonNull(tag, "tag");
        BoundedByteArrayOutputStream out = new BoundedByteArrayOutputStream(MAX_UNCOMPRESSED_BYTES);
        try {
            BinaryTagIO.writer().write(tag, out, BinaryTagIO.Compression.NONE);
        } catch (SizeLimitExceededException e) {
            throw new IllegalArgumentException(
                    "Attachment NBT exceeds maximum uncompressed size of " + MAX_UNCOMPRESSED_BYTES + " bytes", e);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to measure attachment NBT size", e);
        }
        try (ByteArrayInputStream in = new ByteArrayInputStream(out.toByteArray())) {
            BinaryTagIO.reader(MAX_UNCOMPRESSED_BYTES).read(in, BinaryTagIO.Compression.NONE);
        } catch (IOException e) {
            throw new IllegalArgumentException(
                    "Attachment NBT exceeds Adventure reader limits (" + MAX_UNCOMPRESSED_BYTES + " bytes)", e);
        }
    }

    /**
     * Encodes a {@link CompoundBinaryTag} into GZIP-compressed NBT bytes.
     */
    public static byte[] toGzipBytes(CompoundBinaryTag tag) {
        validateReadable(tag);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            BinaryTagIO.writer().write(tag, out, BinaryTagIO.Compression.GZIP);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to encode attachment NBT to GZIP bytes", e);
        }
    }

    /**
     * Decodes GZIP-compressed NBT bytes into a {@link CompoundBinaryTag}.
     */
    public static CompoundBinaryTag fromGzipBytes(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length == 0) {
            throw new IllegalArgumentException("Attachment NBT bytes must not be empty");
        }
        try (ByteArrayInputStream in = new ByteArrayInputStream(bytes)) {
            return BinaryTagIO.reader(MAX_UNCOMPRESSED_BYTES).read(in, BinaryTagIO.Compression.GZIP);
        } catch (IOException e) {
            throw new IllegalArgumentException("Failed to decode GZIP NBT bytes into CompoundBinaryTag", e);
        }
    }

    private static final class BoundedByteArrayOutputStream extends ByteArrayOutputStream {
        private final long maxBytes;

        BoundedByteArrayOutputStream(long maxBytes) {
            this.maxBytes = maxBytes;
        }

        @Override
        public void write(int b) {
            if (count + 1L > maxBytes) {
                throw new SizeLimitExceededException();
            }
            super.write(b);
        }

        @Override
        public void write(byte[] b, int off, int len) {
            Objects.checkFromIndexSize(off, len, b.length);
            if (count + (long) len > maxBytes) {
                throw new SizeLimitExceededException();
            }
            super.write(b, off, len);
        }
    }

    private static final class SizeLimitExceededException extends RuntimeException {
    }
}
