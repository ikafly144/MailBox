package net.sabafly.mailbox.api.attachment;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.BinaryTagTypes;
import net.kyori.adventure.nbt.CompoundBinaryTag;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Platform-independent representation of a Minecraft item stack backed by
 * Adventure's immutable {@link CompoundBinaryTag}.
 * <p>
 * The NBT compound follows vanilla Minecraft's item stack serialization layout
 * (with optional root {@code DataVersion} for cross-version DataFixer
 * migration) and can be serialized to/from standard GZIP-compressed NBT bytes
 * compatible with Paper's {@code ItemStack#serializeAsBytes()} and Fabric's
 * {@code NbtIo}.
 *
 * @param nbt immutable NBT compound describing the item stack
 */
public record MailItem(CompoundBinaryTag nbt) {

    public static final String KEY_ID = "id";
    public static final String KEY_COUNT = "count";
    public static final String KEY_DATA_VERSION = "DataVersion";

    /**
     * Maximum uncompressed NBT size in bytes accepted when constructing,
     * encoding, or decoding a {@link MailItem}, aligned with Adventure's
     * default {@link BinaryTagIO#reader()} limit.
     */
    public static final long MAX_UNCOMPRESSED_BYTES = 131_082L;

    public MailItem {
        Objects.requireNonNull(nbt, "nbt");
        validateReadable(nbt);
    }

    /**
     * Wraps an existing NBT compound as a {@link MailItem}.
     *
     * @throws IllegalArgumentException if the NBT exceeds Adventure's
     *                                  {@link #MAX_UNCOMPRESSED_BYTES} read
     *                                  limit or maximum nesting depth
     */
    public static MailItem of(CompoundBinaryTag nbt) {
        return new MailItem(nbt);
    }

    /**
     * Creates a minimal {@link MailItem} with the given namespaced item identifier and count {@code 1}.
     */
    public static MailItem of(Key itemId) {
        return of(itemId, 1);
    }

    /**
     * Creates a minimal {@link MailItem} with the given namespaced item identifier and stack count.
     */
    public static MailItem of(Key itemId, int count) {
        Objects.requireNonNull(itemId, "itemId");
        if (count < 1) {
            throw new IllegalArgumentException("Item count must be >= 1, got: " + count);
        }
        return new MailItem(CompoundBinaryTag.builder()
                .putString(KEY_ID, itemId.asString())
                .putInt(KEY_COUNT, count)
                .build());
    }

    /**
     * Decodes a {@link MailItem} from GZIP-compressed NBT bytes (such as those
     * produced by Paper's {@code ItemStack#serializeAsBytes()} or
     * {@link #toGzipBytes()}).
     *
     * @param bytes GZIP-compressed NBT bytes
     * @return decoded {@link MailItem}
     * @throws IllegalArgumentException if {@code bytes} is empty, not valid
     *                                  GZIP-compressed NBT, or exceeds
     *                                  {@link #MAX_UNCOMPRESSED_BYTES}
     */
    public static MailItem fromGzipBytes(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length == 0) {
            throw new IllegalArgumentException("Item NBT bytes must not be empty");
        }
        try (ByteArrayInputStream in = new ByteArrayInputStream(bytes)) {
            CompoundBinaryTag tag = BinaryTagIO.reader(MAX_UNCOMPRESSED_BYTES).read(in, BinaryTagIO.Compression.GZIP);
            return new MailItem(tag);
        } catch (IOException e) {
            throw new IllegalArgumentException("Failed to decode GZIP NBT bytes into MailItem", e);
        }
    }

    /**
     * Encodes this item's NBT compound as GZIP-compressed NBT bytes.
     *
     * @return GZIP-compressed NBT bytes
     * @throws IllegalArgumentException if the NBT exceeds
     *                                  {@link #MAX_UNCOMPRESSED_BYTES}
     */
    public byte[] toGzipBytes() {
        validateReadable(nbt);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            BinaryTagIO.writer().write(nbt, out, BinaryTagIO.Compression.GZIP);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to encode MailItem to GZIP NBT bytes", e);
        }
    }

    private static void validateReadable(CompoundBinaryTag tag) {
        BoundedByteArrayOutputStream out = new BoundedByteArrayOutputStream(MAX_UNCOMPRESSED_BYTES);
        try {
            BinaryTagIO.writer().write(tag, out, BinaryTagIO.Compression.NONE);
        } catch (SizeLimitExceededException e) {
            throw new IllegalArgumentException(
                    "Item NBT exceeds maximum uncompressed size of " + MAX_UNCOMPRESSED_BYTES + " bytes", e);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to measure MailItem NBT size", e);
        }
        try (ByteArrayInputStream in = new ByteArrayInputStream(out.toByteArray())) {
            BinaryTagIO.reader(MAX_UNCOMPRESSED_BYTES).read(in, BinaryTagIO.Compression.NONE);
        } catch (IOException e) {
            throw new IllegalArgumentException(
                    "Item NBT exceeds Adventure reader limits (" + MAX_UNCOMPRESSED_BYTES + " bytes)", e);
        }
    }

    /**
     * Returns the item's namespaced identifier ({@code id} tag) if present and
     * parseable as an Adventure {@link Key}.
     */
    @SuppressWarnings("PatternValidation")
    public Optional<Key> itemId() {
        String raw = nbt.getString(KEY_ID);
        if (raw.isEmpty() || !Key.parseable(raw)) {
            return Optional.empty();
        }
        return Optional.of(Key.key(raw));
    }

    /**
     * Returns the stack count ({@code count} tag, falling back to legacy
     * {@code Count} byte tag or {@code 1}).
     */
    public int count() {
        if (nbt.keySet().contains(KEY_COUNT)) {
            return nbt.getInt(KEY_COUNT, 1);
        }
        if (nbt.keySet().contains("Count")) {
            return nbt.getByte("Count", (byte) 1) & 0xFF;
        }
        return 1;
    }

    /**
     * Returns the Minecraft {@code DataVersion} stored on the root compound, if
     * present.
     */
    public OptionalInt dataVersion() {
        if (nbt.get(KEY_DATA_VERSION) != null && nbt.get(KEY_DATA_VERSION).type() == BinaryTagTypes.INT) {
            return OptionalInt.of(nbt.getInt(KEY_DATA_VERSION));
        }
        return OptionalInt.empty();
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
