package net.sabafly.mailbox.api.storage;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class StorageSpiTest {

    @Test
    void capabilitiesFactoriesWork() {
        DataStoreCapabilities local = DataStoreCapabilities.fullLocal();
        assertFalse(local.isProxy());
        assertTrue(local.supportsTemplates());
        assertTrue(local.supportsAnnouncements());
        assertTrue(local.supportsMetadataQuery());

        DataStoreCapabilities proxy = DataStoreCapabilities.fullProxy();
        assertTrue(proxy.isProxy());
        assertTrue(proxy.supportsTemplates());
        assertTrue(proxy.supportsAnnouncements());
        assertTrue(proxy.supportsMetadataQuery());

        DataStoreCapabilities minimal = DataStoreCapabilities.minimalProxy();
        assertTrue(minimal.isProxy());
        assertFalse(minimal.supportsTemplates());
        assertFalse(minimal.supportsAnnouncements());
        assertFalse(minimal.supportsMetadataQuery());
    }

    @Test
    void storedAttachmentRoundTripsNbtAndPreservesLegacyRawBytesLosslessly() {
        UUID id = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now().withNano(0);
        CompoundBinaryTag nbt = CompoundBinaryTag.builder()
                .putInt("v", 1)
                .putString("text", "Hello world")
                .build();

        StoredAttachment fromNbt = StoredAttachment.ofNbt(
                id, AttachmentType.MESSAGE, "Msg", new byte[] { 1, 2, 3 }, nbt, false, now, Duration.ofHours(1));
        assertEquals(nbt, fromNbt.nbtPayload());
        assertNull(fromNbt.rawPayload());

        byte[] blob = fromNbt.toBlobBytes();
        StoredAttachment parsed = StoredAttachment.fromRawBytes(
                id, AttachmentType.MESSAGE, "Msg", new byte[] { 1, 2, 3 }, blob, false, now, Duration.ofHours(1));
        assertEquals(nbt, parsed.nbtPayload());
        assertArrayEquals(blob, parsed.rawPayload());
        assertArrayEquals(blob, parsed.toBlobBytes());

        // Legacy non-NBT raw bytes are preserved losslessly with null NBT payload
        byte[] legacyRaw = new byte[] { 0x01, 0x02, 0x7F, (byte) 0x80, (byte) 0xFF };
        StoredAttachment legacy = StoredAttachment.fromRawBytes(
                id, AttachmentType.CURRENCY, "Coins", null, legacyRaw, true, null, null);
        assertNull(legacy.nbtPayload());
        assertArrayEquals(legacyRaw, legacy.rawPayload());
        assertArrayEquals(legacyRaw, legacy.toBlobBytes());
    }

    @Test
    void moduleDescriptorStorageProviderFlagDefaultsFalseAndCanBeEnabled() {
        ModuleDescriptor regular = ModuleDescriptor.builder("regular", "Regular", "1.0.0").build();
        assertFalse(regular.storageProvider());

        ModuleDescriptor storage = ModuleDescriptor.builder("custom-db", "Custom DB", "1.0.0")
                .storageProvider(true)
                .build();
        assertTrue(storage.storageProvider());
    }
}
