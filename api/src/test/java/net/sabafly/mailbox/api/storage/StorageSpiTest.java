package net.sabafly.mailbox.api.storage;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.module.ModuleDescriptor;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class StorageSpiTest {

    @Test
    void capabilitiesFactoriesWork() {
        DataStoreCapabilities local = DataStoreCapabilities.fullLocal();
        assertTrue(local.runsLocalScheduling());
        assertFalse(local.supportsPushNotifications());
        assertTrue(local.supportsTemplates());
        assertTrue(local.supportsAnnouncements());
        assertTrue(local.supportsMetadataQuery());
        assertTrue(local.supportsGlobalUserEnumeration());
        assertTrue(local.supportsOfflineUserAccess());

        DataStoreCapabilities proxy = DataStoreCapabilities.fullProxy();
        assertFalse(proxy.runsLocalScheduling());
        assertTrue(proxy.supportsPushNotifications());
        assertTrue(proxy.supportsTemplates());
        assertTrue(proxy.supportsAnnouncements());
        assertTrue(proxy.supportsMetadataQuery());
        assertTrue(proxy.supportsGlobalUserEnumeration());
        assertTrue(proxy.supportsOfflineUserAccess());

        DataStoreCapabilities minimal = DataStoreCapabilities.minimalProxy();
        assertFalse(minimal.runsLocalScheduling());
        assertTrue(minimal.supportsPushNotifications());
        assertFalse(minimal.supportsTemplates());
        assertFalse(minimal.supportsAnnouncements());
        assertFalse(minimal.supportsMetadataQuery());
        assertFalse(minimal.supportsGlobalUserEnumeration());
        assertFalse(minimal.supportsOfflineUserAccess());
    }

    @Test
    void notificationEventValidationAndFactoriesWork() {
        UUID recipientId = UUID.randomUUID();

        NotificationEvent newMail = NotificationEvent.newMail(recipientId, 3);
        assertEquals(recipientId, newMail.recipientId());
        assertEquals(NotificationEventType.NEW_MAIL, newMail.type());
        assertEquals(3, newMail.newMailCount());

        NotificationEvent codUpdated = NotificationEvent.codUpdated(recipientId);
        assertEquals(NotificationEventType.COD_UPDATED, codUpdated.type());
        assertEquals(0, codUpdated.newMailCount());

        NotificationEvent mailUpdated = NotificationEvent.mailUpdated(recipientId);
        assertEquals(NotificationEventType.MAIL_UPDATED, mailUpdated.type());
        assertEquals(0, mailUpdated.newMailCount());

        assertThrows(NullPointerException.class,
                () -> new NotificationEvent(null, NotificationEventType.NEW_MAIL, 1));
        assertThrows(NullPointerException.class,
                () -> new NotificationEvent(recipientId, null, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new NotificationEvent(recipientId, NotificationEventType.MAIL_UPDATED, -1));
        assertThrows(IllegalArgumentException.class,
                () -> NotificationEvent.newMail(recipientId, 0));
    }

    @Test
    void notificationStoreDefaultSubscribeReturnsNoopSubscription() {
        NotificationStore pollingStore = new NotificationStore() {
            @Override
            public CompletableFuture<Void> deleteAllUserNotifications(MailUser user) {
                return CompletableFuture.completedFuture(null);
            }

            @Override
            public CompletableFuture<List<StoredMail>> getAllUserNotifications(MailUser user) {
                return CompletableFuture.completedFuture(List.of());
            }

            @Override
            public CompletableFuture<Map<UUID, Integer>> consumeUnreadNotificationCounts(Collection<UUID> userIds) {
                return CompletableFuture.completedFuture(Map.of());
            }

            @Override
            public CompletableFuture<Map<String, Boolean>> getUserNotificationPreferences(UUID userId) {
                return CompletableFuture.completedFuture(Map.of());
            }

            @Override
            public CompletableFuture<Void> setUserNotificationPreference(UUID userId, String channelId, boolean enabled) {
                return CompletableFuture.completedFuture(null);
            }

            @Override
            public CompletableFuture<Boolean> clearUserNotificationPreference(UUID userId, String channelId) {
                return CompletableFuture.completedFuture(false);
            }
        };

        assertThrows(NullPointerException.class, () -> pollingStore.subscribeNotifications(null));

        NotificationSubscription sub = pollingStore.subscribeNotifications(_ -> {});
        assertSame(NotificationSubscription.noop(), sub);
        assertFalse(sub.isActive());
        assertDoesNotThrow(sub::unsubscribe);
        assertDoesNotThrow(sub::close);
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
