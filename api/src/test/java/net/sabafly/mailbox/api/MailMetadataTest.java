package net.sabafly.mailbox.api;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.attachment.MailAttachment;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailDraft;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailMetadataKeys;
import net.sabafly.mailbox.api.model.MailTemplate;
import net.sabafly.mailbox.api.model.MailTemplateDraft;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.SystemUser;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MailMetadataTest {

    @Test
    void typedGettersPuttersAndNamespacedKeyInteropWork() {
        Key strKey = Key.key("auctionhouse", "listing_id");
        Key intKey = Key.key("auctionhouse", "quantity");
        Key longKey = Key.key("auctionhouse", "timestamp");
        Key doubleKey = Key.key("auctionhouse", "unit_price");
        Key boolKey = Key.key("auctionhouse", "verified");
        Key uuidKey = Key.key("otherplugin", "seller_id");
        NamespacedKey bukkitLookup = new NamespacedKey("auctionhouse", "listing_id");
        UUID sampleUuid = UUID.randomUUID();

        MailMetadata meta = MailMetadata.builder()
                .put(bukkitLookup, "AUC-42")
                .put(intKey, 64)
                .put(longKey, 1_700_000_000_000L)
                .put(doubleKey, 12.5)
                .put(boolKey, true)
                .put(uuidKey, sampleUuid)
                .put(Key.key("otherplugin", "bad_bool"), "yes")
                .build();

        assertFalse(meta.isEmpty());
        assertEquals(7, meta.size());
        assertTrue(meta.containsKey(strKey));
        assertTrue(meta.containsKey(bukkitLookup));
        assertEquals(Optional.of("AUC-42"), meta.getString(strKey));
        assertEquals(Optional.of("AUC-42"), meta.getString(bukkitLookup));
        assertEquals(OptionalInt.of(64), meta.getInt(intKey));
        assertEquals(OptionalLong.of(1_700_000_000_000L), meta.getLong(longKey));
        assertEquals(OptionalDouble.of(12.5), meta.getDouble(doubleKey));
        assertEquals(Optional.of(Boolean.TRUE), meta.getBoolean(boolKey));
        assertEquals(Optional.of(sampleUuid), meta.getUuid(uuidKey));
        assertTrue(meta.matches(strKey, "AUC-42"));
        assertFalse(meta.matches(strKey, "AUC-99"));

        // Unparseable values return empty optionals
        assertEquals(OptionalInt.empty(), meta.getInt(strKey));
        assertEquals(OptionalLong.empty(), meta.getLong(strKey));
        assertEquals(OptionalDouble.empty(), meta.getDouble(strKey));
        assertEquals(Optional.empty(), meta.getBoolean(Key.key("otherplugin", "bad_bool")));
        assertEquals(Optional.empty(), meta.getUuid(strKey));

        // Namespace filtering and selective clearing
        assertEquals(5, meta.byNamespace("auctionhouse").size());
        assertEquals(2, meta.byNamespace("otherplugin").size());
        MailMetadata trimmed = meta.toBuilder().removeNamespace("otherplugin").build();
        assertEquals(5, trimmed.size());
        assertTrue(trimmed.byNamespace("otherplugin").isEmpty());
        assertEquals(Optional.of("AUC-42"), trimmed.getString(strKey));
    }

    @Test
    void validatesKeyLengthAndFiniteDoubles() {
        assertThrows(IllegalArgumentException.class,
                () -> MailMetadata.builder().put(Key.key("test", "num"), Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> MailMetadata.builder().put(Key.key("test", "num"), Double.POSITIVE_INFINITY));

        String value245 = "a".repeat(245); // "ns:" (3) + 245 = 248 <= 255
        MailMetadata validMax = MailMetadata.of(Key.key("ns", value245), "ok");
        assertEquals(1, validMax.size());

        String value253 = "a".repeat(253); // "ns:" (3) + 253 = 256 > 255
        assertThrows(IllegalArgumentException.class,
                () -> MailMetadata.of(Key.key("ns", value253), "too_long"));
    }

    @Test
    void reservedMailboxNamespaceIsProtectedOnDraftsAndTemplates() {
        assertTrue(MailMetadataKeys.isReserved(MailMetadataKeys.SOURCE));
        assertTrue(MailMetadataKeys.isReserved(Key.key("mailbox", "anything")));
        assertFalse(MailMetadataKeys.isReserved(Key.key("myplugin", "source")));
        assertThrows(IllegalArgumentException.class,
                () -> MailMetadataKeys.requireNotReserved(MailMetadataKeys.REPLY_TO));

        MailUser sender = Mockito.mock(SystemUser.class);
        MailUser receiver = Mockito.mock(SystemUser.class);

        assertThrows(IllegalArgumentException.class, () -> MailDraft.builder()
                .sender(sender)
                .receiver(receiver)
                .subject("Sub")
                .putMetadata(MailMetadataKeys.SOURCE, "spoofed")
                .build());

        assertThrows(IllegalArgumentException.class, () -> new MailDraft(
                sender, receiver, "Sub", "Body", List.of(), false, 0.0, null,
                MailMetadata.of(MailMetadataKeys.TEMPLATE_ID, UUID.randomUUID().toString())));

        assertThrows(IllegalArgumentException.class, () -> MailTemplateDraft.builder()
                .subject("Tpl")
                .metadata(Map.of(MailMetadataKeys.SEND_FEE, "999"))
                .build());

        MailDraft legacy = new MailDraft(sender, receiver, "Legacy", "Body", List.of(), false, 0.0, null);
        assertTrue(legacy.metadata().isEmpty());

        MailTemplateDraft legacyTpl = new MailTemplateDraft(
                "Tpl", "Body", sender, List.of(), false, null, null, null, null, 0.0);
        assertTrue(legacyTpl.metadata().isEmpty());
    }

    @Test
    void mailAndTemplateDefaultMetadataMethodsReturnEmpty() {
        MailUser user = Mockito.mock(SystemUser.class);
        Mail stubMail = new Mail() {
            @Override
            public UUID id() {
                return UUID.randomUUID();
            }

            @Override
            public MailUser sender() {
                return user;
            }

            @Override
            public MailUser receiver() {
                return user;
            }

            @Override
            public String subject() {
                return "Sub";
            }

            @Override
            public String content() {
                return "Body";
            }

            @Override
            public Instant sentAt() {
                return Instant.now();
            }

            @Override
            public boolean read() {
                return false;
            }

            @Override
            public List<MailAttachment<?>> attachments() {
                return List.of();
            }
        };
        assertEquals(MailMetadata.empty(), stubMail.metadata());

        MailTemplate stubTemplate = new MailTemplate() {
            @Override
            public UUID id() {
                return UUID.randomUUID();
            }

            @Override
            public String subject() {
                return "Sub";
            }

            @Override
            public String content() {
                return "Body";
            }

            @Override
            public MailUser sender() {
                return user;
            }

            @Override
            public List<net.sabafly.mailbox.api.attachment.Attachment<?>> attachments() {
                return List.of();
            }

            @Override
            public boolean autoSend() {
                return false;
            }

            @Override
            public LocalDateTime startTime() {
                return null;
            }

            @Override
            public LocalDateTime endTime() {
                return null;
            }

            @Override
            public java.time.Duration interval() {
                return null;
            }

            @Override
            public String permission() {
                return null;
            }
        };
        assertEquals(MailMetadata.empty(), stubTemplate.metadata());
    }
}
