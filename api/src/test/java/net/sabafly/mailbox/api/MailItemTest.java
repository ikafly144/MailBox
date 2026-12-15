package net.sabafly.mailbox.api;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.sabafly.mailbox.api.attachment.MailItem;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;

class MailItemTest {

    @Test
    void gzipRoundTripPreservesNbtAndAccessorsWork() {
        CompoundBinaryTag components = CompoundBinaryTag.builder()
                .putString("minecraft:custom_name", "\"Magic Blade\"")
                .build();
        CompoundBinaryTag root = CompoundBinaryTag.builder()
                .putInt(MailItem.KEY_DATA_VERSION, 4325)
                .putString(MailItem.KEY_ID, "minecraft:diamond_sword")
                .putInt(MailItem.KEY_COUNT, 1)
                .put("components", components)
                .build();

        MailItem original = MailItem.of(root);
        assertEquals(Optional.of(Key.key("minecraft", "diamond_sword")), original.itemId());
        assertEquals(1, original.count());
        assertEquals(OptionalInt.of(4325), original.dataVersion());

        byte[] gzip = original.toGzipBytes();
        assertTrue(gzip.length > 2);
        // Standard GZIP magic bytes 0x1f 0x8b
        assertEquals((byte) 0x1f, gzip[0]);
        assertEquals((byte) 0x8b, gzip[1]);

        MailItem restored = MailItem.fromGzipBytes(gzip);
        assertEquals(original, restored);
        assertEquals(original.nbt(), restored.nbt());
        assertEquals(Optional.of(Key.key("minecraft", "diamond_sword")), restored.itemId());
        assertEquals(OptionalInt.of(4325), restored.dataVersion());
    }

    @Test
    void supportsLegacyCountAndRejectsInvalidBytes() {
        MailItem legacy = MailItem.of(CompoundBinaryTag.builder()
                .putString(MailItem.KEY_ID, "minecraft:apple")
                .putByte("Count", (byte) 16)
                .build());
        assertEquals(16, legacy.count());
        assertEquals(OptionalInt.empty(), legacy.dataVersion());

        assertThrows(IllegalArgumentException.class, () -> MailItem.fromGzipBytes(new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> MailItem.fromGzipBytes(new byte[] { 1, 2, 3, 4 }));
    }

    @Test
    void enforcesUncompressedSizeLimitConsistentlyAcrossConstructionAndRoundTrip() {
        CompoundBinaryTag oversizedBytes = CompoundBinaryTag.builder()
                .putString(MailItem.KEY_ID, "minecraft:paper")
                .putByteArray("payload", new byte[200_000])
                .build();
        assertThrows(IllegalArgumentException.class, () -> MailItem.of(oversizedBytes));

        // Strings count 2 bytes per UTF-16 char in Adventure's TrackingDataInput
        String chunk = "a".repeat(30_000);
        CompoundBinaryTag oversizedStrings = CompoundBinaryTag.builder()
                .putString(MailItem.KEY_ID, "minecraft:paper")
                .putString("s1", chunk)
                .putString("s2", chunk)
                .putString("s3", chunk)
                .build();
        assertThrows(IllegalArgumentException.class, () -> MailItem.of(oversizedStrings));

        CompoundBinaryTag nearLimit = CompoundBinaryTag.builder()
                .putString(MailItem.KEY_ID, "minecraft:paper")
                .putByteArray("payload", new byte[120_000])
                .build();
        MailItem item = MailItem.of(nearLimit);
        MailItem restored = MailItem.fromGzipBytes(item.toGzipBytes());
        assertEquals(item, restored);
    }
}
