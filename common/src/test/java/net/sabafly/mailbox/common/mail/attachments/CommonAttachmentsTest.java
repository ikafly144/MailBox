package net.sabafly.mailbox.common.mail.attachments;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CurrencyContent;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.api.storage.StoredAttachment;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.module.builtin.attachments.CommonBuiltinAttachmentsModule;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.common.storage.CommonAttachmentCodec;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CommonAttachmentsTest {

    @Test
    void attachmentIconAndMailItemOfKeyRoundTrip() {
        AttachmentIcon def = AttachmentIcon.defaultIcon();
        assertNull(def.toMailItem());

        Key diamond = Key.key("minecraft:diamond");
        AttachmentIcon itemIdIcon = AttachmentIcon.of(diamond);
        MailItem itemFromKey = itemIdIcon.toMailItem();
        assertNotNull(itemFromKey);
        assertEquals(diamond, itemFromKey.itemId().orElseThrow());
        assertEquals(1, itemFromKey.count());

        MailItem custom = MailItem.of(Key.key("minecraft:emerald"), 5);
        assertEquals(5, custom.count());
        AttachmentIcon customIcon = AttachmentIcon.of(custom);
        assertSame(custom, customIcon.toMailItem());
        assertEquals(AttachmentIcon.DEFAULT, AttachmentIcon.fromNullable(null));
        assertThrows(IllegalArgumentException.class, () -> MailItem.of(diamond, 0));
    }

    @Test
    void commonAttachmentCodecAndFactoryRoundTripMessageCommandCurrencyAndUnknown() {
        ModuleExtensions extensions = new ModuleExtensions();
        CommonBuiltinAttachmentsModule.registerDefaultHandlers(extensions);
        CommonAttachmentCodec codec = new CommonAttachmentCodec(
                extensions, () -> MailItem.of(Key.key("minecraft:paper")).toGzipBytes());
        CommonAttachmentFactory factory = new CommonAttachmentFactory();

        // 1. Message
        Attachment<?> msgApi = factory.message(Component.text("Hello Common"))
                .name("Greeting")
                .expireDuration(Duration.ofDays(3))
                .build();
        CommonAttachment<?> msg = codec.fromApi(msgApi);
        StoredAttachment storedMsg = codec.toStoredAttachment(msg);
        CommonAttachment<?> loadedMsg = codec.fromStoredAttachment(storedMsg);
        assertInstanceOf(CommonMessageAttachment.class, loadedMsg);
        assertEquals("Greeting", loadedMsg.getPlainName());
        assertEquals(Duration.ofDays(3), loadedMsg.expireDuration());
        assertFalse(loadedMsg.isTemplate());
        assertTrue(loadedMsg.createTemplateCopy().isTemplate());
        assertTrue(loadedMsg.create(true).opened());

        // 2. Command
        Attachment<?> cmdApi = factory.command("give %player% diamond 1").name("Reward").build();
        CommonAttachment<?> cmd = codec.fromApi(cmdApi);
        CommonAttachment<?> loadedCmd = codec.fromStoredAttachment(codec.toStoredAttachment(cmd));
        assertInstanceOf(CommonCommandAttachment.class, loadedCmd);
        assertEquals("give %player% diamond 1", ((CommonCommandAttachment) loadedCmd).content().value());

        // 3. Currency + withCurrency pinning
        CurrencyId gold = CurrencyId.parse("vault:gold");
        Attachment<?> curApi = factory.currency(new BigDecimal("125.50"), null).build();
        CommonAttachment<?> cur = codec.fromApi(curApi);
        CommonAttachment<?> pinned = cur.withCurrency(gold);
        assertInstanceOf(CommonCurrencyAttachment.class, pinned);
        assertEquals(gold, ((CommonCurrencyAttachment) pinned).content().currency());
        CommonAttachment<?> loadedCur = codec.fromStoredAttachment(codec.toStoredAttachment(pinned));
        assertInstanceOf(CommonCurrencyAttachment.class, loadedCur);
        assertEquals(new BigDecimal("125.50"), ((CommonCurrencyAttachment) loadedCur).content().amount());
        assertEquals(gold, ((CommonCurrencyAttachment) loadedCur).content().currency());

        // 4. Unknown (lossless NBT round-trip)
        AttachmentType customType = AttachmentType.of("thirdparty", "voucher");
        CompoundBinaryTag customTag = CompoundBinaryTag.builder().putString("code", "VIP-2026").build();
        Attachment<?> unkApi = factory.nbt(customType, customTag).name("VIP Voucher").build();
        CommonAttachment<?> unk = codec.fromApi(unkApi);
        assertTrue(unk.isUnknown());
        assertFalse(unk.canOpen());
        assertThrows(UnsupportedOperationException.class, () -> unk.apply(UUID.randomUUID()));
        CommonAttachment<?> loadedUnk = codec.fromStoredAttachment(codec.toStoredAttachment(unk));
        assertInstanceOf(CommonUnknownAttachment.class, loadedUnk);
        assertEquals("VIP-2026", loadedUnk.toNbt().getString("code"));
    }

    @Test
    void legacyCurrencyAndMessagePayloadsDecodeCleanly() {
        // Legacy 8-byte double currency payload
        byte[] legacyDouble = ByteBuffer.allocate(8).putDouble(42.25).array();
        CommonCurrencyAttachment decodedDouble = CommonCurrencyAttachment.deserialize(
                UUID.randomUUID(), "42.25", false, legacyDouble,
                CommonCurrencyAttachment.DEFAULT_ICON, LocalDateTime.now(), null);
        assertEquals(0, BigDecimal.valueOf(42.25).compareTo(decodedDouble.content().amount()));
        assertNull(decodedDouble.content().currency());

        // V1 binary currency payload
        CurrencyId gems = CurrencyId.parse("vault:gems");
        byte[] v1 = CommonCurrencyAttachment.encodePayload(new BigDecimal("999.99"), gems);
        CommonCurrencyAttachment decodedV1 = CommonCurrencyAttachment.deserialize(
                UUID.randomUUID(), "999.99", false, v1,
                CommonCurrencyAttachment.DEFAULT_ICON, LocalDateTime.now(), null);
        assertEquals(new BigDecimal("999.99"), decodedV1.content().amount());
        assertEquals(gems, decodedV1.content().currency());

        // Legacy UTF-8 message payload
        byte[] legacyMsg = "Plain legacy text".getBytes(StandardCharsets.UTF_8);
        CommonMessageAttachment decodedMsg = CommonMessageAttachment.deserialize(
                UUID.randomUUID(), "Legacy", false, legacyMsg,
                CommonMessageAttachment.DEFAULT_ICON, LocalDateTime.now(), null);
        assertEquals(Component.text("Plain legacy text"), decodedMsg.content().value());
    }

    @Test
    void commonApiAttachmentAdapterPinsCurrencyAndDelegatesClaim() {
        AttachmentHandler handler = mock(AttachmentHandler.class);
        UUID playerId = UUID.randomUUID();
        CurrencyId gold = CurrencyId.parse("vault:gold");

        Attachment<CurrencyContent> raw = new Attachment<>() {
            @Override public AttachmentType type() { return AttachmentType.CURRENCY; }
            @Override public String name() { return "50 Gold"; }
            @Override public Component displayName() { return Component.text("50 Gold"); }
            @Override public CurrencyContent content() { return new CurrencyContent(BigDecimal.valueOf(50), null); }
            @Override public MailItem icon() { return null; }
            @Override public Component format() { return Component.text("50 Gold"); }
            @Override public Duration expireDuration() { return null; }
        };

        CommonApiAttachmentAdapter<CurrencyContent> adapter = new CommonApiAttachmentAdapter<>(
                raw, handler, UUID.randomUUID(), "50 Gold", false,
                CommonCurrencyAttachment.encodeNbt(BigDecimal.valueOf(50), null),
                AttachmentIcon.defaultIcon(), LocalDateTime.now(), null);

        CommonApiAttachmentAdapter<CurrencyContent> pinned = adapter.withCurrency(gold);
        assertNotSame(adapter, pinned);
        assertEquals(gold, pinned.content().currency());
        assertEquals("vault:gold", pinned.toNbt().getString("currency"));

        when(handler.claim(playerId, raw)).thenReturn(true);
        assertDoesNotThrow(() -> adapter.apply(playerId));
    }
}
