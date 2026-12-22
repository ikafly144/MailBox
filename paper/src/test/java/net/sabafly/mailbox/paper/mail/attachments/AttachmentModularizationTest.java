package net.sabafly.mailbox.paper.mail.attachments;

import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.ByteArrayBinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.AttachmentNbt;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CurrencyContent;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.attachment.MailAttachment;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.attachment.MessageContent;
import net.sabafly.mailbox.api.attachment.NbtAttachmentContent;
import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.mail.attachments.CommonApiAttachmentAdapter;
import net.sabafly.mailbox.common.mail.attachments.CommonCommandAttachment;
import net.sabafly.mailbox.common.mail.attachments.CommonCurrencyAttachment;
import net.sabafly.mailbox.common.mail.attachments.CommonMessageAttachment;
import net.sabafly.mailbox.common.mail.attachments.CommonUnknownAttachment;
import net.sabafly.mailbox.common.module.builtin.attachments.CommonBuiltinAttachmentsModule;
import net.sabafly.mailbox.common.module.extension.ExtensionRegistration;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.common.storage.CommonAttachmentCodec;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.module.builtin.attachments.BuiltinAttachmentsModule;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class AttachmentModularizationTest {

    private static List<ExtensionRegistration> registerAllDefaultHandlers(
            ModuleExtensions extensions,
            ItemCodec itemCodec) {
        List<ExtensionRegistration> regs = new ArrayList<>();
        regs.addAll(CommonBuiltinAttachmentsModule.registerDefaultHandlers(extensions));
        regs.addAll(BuiltinAttachmentsModule.registerDefaultHandlers(extensions, itemCodec));
        return regs;
    }

    private static CommonAttachmentCodec codec(ModuleExtensions extensions) {
        return new CommonAttachmentCodec(extensions, () -> new byte[0]);
    }

    @Test
    void builtinHandlersRoundTripNbtAndFallbackToLegacyPayloads() {
        ItemStack diamond = Mockito.mock(ItemStack.class);
        when(diamond.clone()).thenReturn(diamond);
        UUID id = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now();

        // Legacy ItemStack GZIP NBT (no 'item' wrapper key) decodes cleanly through registered ItemHandler
        CompoundBinaryTag legacyVanillaItemTag = CompoundBinaryTag.builder()
                .putString("id", "minecraft:diamond")
                .putInt("count", 4)
                .build();
        byte[] legacyItemGzip = AttachmentNbt.toGzipBytes(legacyVanillaItemTag);
        ItemCodec stubCodec = new ItemCodec() {
            @Override
            public byte[] serialize(ItemStack item) {
                return legacyItemGzip;
            }

            @Override
            public ItemStack deserialize(byte[] data) {
                assertEquals(legacyVanillaItemTag, AttachmentNbt.fromGzipBytes(data));
                return diamond;
            }

            @Override
            public byte[] fallbackPreviewBytes() {
                return legacyItemGzip;
            }
        };

        ModuleExtensions extensions = new ModuleExtensions();
        List<ExtensionRegistration> regs = registerAllDefaultHandlers(extensions, stubCodec);
        assertEquals(4, extensions.attachmentHandlers().size());
        CommonAttachmentCodec attachmentCodec = codec(extensions);
        AttachmentIcon icon = AttachmentIcon.defaultIcon();

        CommonAttachment<?> legacyItem = attachmentCodec.deserialize(
                AttachmentType.ITEM, id, "Diamond", false, legacyItemGzip, icon, now, null);
        assertInstanceOf(ItemAttachment.class, legacyItem);
        assertSame(diamond, ((ItemAttachment) legacyItem).itemStack());

        // Unified NBT ItemAttachment round-trip
        byte[] unifiedItemBytes = ((ItemAttachment) legacyItem).serialize(stubCodec);
        assertTrue(AttachmentNbt.fromGzipBytes(unifiedItemBytes).keySet().contains("item"));
        CommonAttachment<?> unifiedItem = attachmentCodec.deserialize(
                AttachmentType.ITEM, id, "Diamond", false, unifiedItemBytes, icon, now, null);
        assertInstanceOf(ItemAttachment.class, unifiedItem);
        assertSame(diamond, ((ItemAttachment) unifiedItem).itemStack());

        // Command attachment: unified NBT + legacy UTF-8
        CommonCommandAttachment cmd = new CommonCommandAttachment(
                id, "Cmd", false, icon, now, Duration.ofHours(1), "say hi");
        byte[] cmdBytes = cmd.serialize();
        assertTrue(AttachmentNbt.looksLikeGzip(cmdBytes));
        CommonAttachment<?> decodedCmd = attachmentCodec.deserialize(
                AttachmentType.COMMAND, id, "Cmd", false, cmdBytes, icon, now, Duration.ofHours(1));
        assertInstanceOf(CommonCommandAttachment.class, decodedCmd);
        assertEquals("say hi", ((CommonCommandAttachment) decodedCmd).content().value());

        CommonAttachment<?> legacyCmd = attachmentCodec.deserialize(
                AttachmentType.COMMAND, id, "Cmd", false, "say legacy".getBytes(StandardCharsets.UTF_8),
                icon, now, null);
        assertEquals("say legacy", ((CommonCommandAttachment) legacyCmd).content().value());

        // Message attachment: unified NBT + legacy UTF-8
        CommonMessageAttachment msg = new CommonMessageAttachment(
                id, "Msg", false, icon, now, null, Component.text("Hello"));
        byte[] msgBytes = msg.serialize();
        assertTrue(AttachmentNbt.looksLikeGzip(msgBytes));
        CommonAttachment<?> decodedMsg = attachmentCodec.deserialize(
                AttachmentType.MESSAGE, id, "Msg", false, msgBytes, icon, now, null);
        assertInstanceOf(CommonMessageAttachment.class, decodedMsg);

        // Currency attachment: unified NBT + legacy 8-byte double preserving icon
        AttachmentIcon customIcon = AttachmentIcon.of(MailItem.of(net.kyori.adventure.key.Key.key("minecraft:emerald")));
        CommonCurrencyAttachment cur = new CommonCurrencyAttachment(
                id, "Cur", false, customIcon, now, null, new BigDecimal("123.45"), null);
        byte[] curBytes = cur.serialize();
        assertTrue(AttachmentNbt.looksLikeGzip(curBytes));
        CommonAttachment<?> decodedCur = attachmentCodec.deserialize(
                AttachmentType.CURRENCY, id, "Cur", false, curBytes, customIcon, now, null);
        assertInstanceOf(CommonCurrencyAttachment.class, decodedCur);
        assertEquals(customIcon, decodedCur.attachmentIcon());
        assertEquals(0, new BigDecimal("123.45").compareTo(((CommonCurrencyAttachment) decodedCur).content().amount()));

        byte[] legacyDouble = ByteBuffer.allocate(8).putDouble(50.5).array();
        CommonAttachment<?> legacyCur = attachmentCodec.deserialize(
                AttachmentType.CURRENCY, id, "LegacyCur", false, legacyDouble, customIcon, now, null);
        assertInstanceOf(CommonCurrencyAttachment.class, legacyCur);
        assertEquals(customIcon, legacyCur.attachmentIcon());
        assertEquals(0, new BigDecimal("50.5").compareTo(((CommonCurrencyAttachment) legacyCur).content().amount()));

        regs.forEach(ExtensionRegistration::unregister);
        assertTrue(extensions.attachmentHandlers().isEmpty());
    }

    @Test
    void unknownAttachmentPreservesRawBytesLosslesslyAndSupportsModuleHotRegistration() {
        ModuleExtensions extensions = new ModuleExtensions();
        CommonAttachmentCodec attachmentCodec = codec(extensions);
        AttachmentIcon icon = AttachmentIcon.defaultIcon();
        UUID id = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now();

        AttachmentType voucherType = AttachmentType.of("myplugin", "voucher");
        CompoundBinaryTag payload = CompoundBinaryTag.builder()
                .putString("code", "VIP-2026")
                .putInt("uses", 3)
                .build();
        byte[] nbtBytes = AttachmentNbt.toGzipBytes(payload);

        // 1. Without registered handler -> CommonUnknownAttachment preserves bytes & blocks claim
        CommonAttachment<?> unknown = attachmentCodec.deserialize(
                voucherType, id, "VIP Voucher", false, nbtBytes, icon, now, Duration.ofDays(7));
        assertInstanceOf(CommonUnknownAttachment.class, unknown);
        assertFalse(unknown.canOpen());
        assertFalse(unknown.canClaim());
        assertFalse(unknown.checkRequirement(UUID.randomUUID()));
        assertArrayEquals(nbtBytes, unknown.serialize());
        assertEquals(payload, unknown.toNbt());
        assertInstanceOf(NbtAttachmentContent.class, unknown.content());
        assertThrows(UnsupportedOperationException.class, () -> unknown.apply(UUID.randomUUID()));

        // Mail containing only UnknownAttachment is protected as unclaimed, but not claimable in UI
        Mail mailWithUnknown = Mockito.mock(Mail.class, Mockito.CALLS_REAL_METHODS);
        when(mailWithUnknown.codStatus()).thenReturn(CodStatus.NONE);
        when(mailWithUnknown.attachments()).thenReturn(List.<MailAttachment<?>>of(unknown));
        assertTrue(mailWithUnknown.hasUnclaimedAttachments());
        assertFalse(mailWithUnknown.hasClaimableAttachments());

        // Non-GZIP arbitrary bytes from an external system are also preserved verbatim
        byte[] opaqueBytes = new byte[] { 1, 2, 3, 4, 5 };
        CommonAttachment<?> opaqueUnknown = attachmentCodec.deserialize(
                voucherType, id, "Opaque", false, opaqueBytes, icon, now, null);
        assertInstanceOf(CommonUnknownAttachment.class, opaqueUnknown);
        assertArrayEquals(opaqueBytes, opaqueUnknown.serialize());

        // 2. Registering a module handler decodes the same bytes into the module type
        ExtensionRegistration reg = extensions.registerAttachmentHandler(new AttachmentHandler() {
            @Override
            public AttachmentType type() {
                return voucherType;
            }

            @Override
            public Attachment<?> deserializeNbt(
                    UUID attId, String name, boolean received, CompoundBinaryTag tag,
                    MailItem preview, LocalDateTime recvTime, Duration exp) {
                return new CommonCommandAttachment(
                        attId, name, received, AttachmentIcon.fromNullable(preview),
                        recvTime, exp, "voucher redeem " + tag.getString("code"));
            }
        });

        CommonAttachment<?> resolved = attachmentCodec.deserialize(
                voucherType, id, "VIP Voucher", false, nbtBytes, icon, now, Duration.ofDays(7));
        assertInstanceOf(CommonCommandAttachment.class, resolved);
        assertTrue(resolved.canOpen());
        assertEquals("voucher redeem VIP-2026", ((CommonCommandAttachment) resolved).content().value());

        // 3. Handler decode failure falls back losslessly to CommonUnknownAttachment instead of crashing
        AttachmentType brokenType = AttachmentType.of("myplugin", "broken");
        extensions.registerAttachmentHandler(new AttachmentHandler() {
            @Override
            public AttachmentType type() {
                return brokenType;
            }

            @Override
            public Attachment<?> deserializeNbt(
                    UUID attId, String name, boolean received, CompoundBinaryTag tag,
                    MailItem preview, LocalDateTime recvTime, Duration exp) {
                throw new IllegalStateException("corrupted payload");
            }
        });
        CommonAttachment<?> fallback = attachmentCodec.deserialize(
                brokenType, id, "Broken", false, nbtBytes, icon, now, null);
        assertInstanceOf(CommonUnknownAttachment.class, fallback);
        assertArrayEquals(nbtBytes, fallback.serialize());

        // 4. Unregistering reverts cleanly to CommonUnknownAttachment
        reg.unregister();
        CommonAttachment<?> reverted = attachmentCodec.deserialize(
                voucherType, id, "VIP Voucher", false, nbtBytes, icon, now, Duration.ofDays(7));
        assertInstanceOf(CommonUnknownAttachment.class, reverted);
        assertArrayEquals(nbtBytes, reverted.serialize());
    }

    @Test
    void hasClaimableAttachmentsExcludesClaimedMessageAttachments() {
        LocalDateTime now = LocalDateTime.now();

        CommonMessageAttachment claimedMessage = new CommonMessageAttachment(
                UUID.randomUUID(), "Notice", true, AttachmentIcon.defaultIcon(), now, Duration.ofDays(7),
                Component.text("Read me"));
        assertTrue(claimedMessage.canOpen());
        assertTrue(claimedMessage.claimed());

        Mail mailWithClaimedMessage = Mockito.mock(Mail.class, Mockito.CALLS_REAL_METHODS);
        when(mailWithClaimedMessage.codStatus()).thenReturn(CodStatus.NONE);
        when(mailWithClaimedMessage.attachments()).thenReturn(List.<MailAttachment<?>>of(claimedMessage));
        assertFalse(mailWithClaimedMessage.hasClaimableAttachments());

        CommonMessageAttachment unclaimedMessage = new CommonMessageAttachment(
                UUID.randomUUID(), "Notice", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(7),
                Component.text("Read me"));
        Mail mailWithUnclaimedMessage = Mockito.mock(Mail.class, Mockito.CALLS_REAL_METHODS);
        when(mailWithUnclaimedMessage.codStatus()).thenReturn(CodStatus.NONE);
        when(mailWithUnclaimedMessage.attachments()).thenReturn(List.<MailAttachment<?>>of(unclaimedMessage));
        assertTrue(mailWithUnclaimedMessage.hasClaimableAttachments());
    }

    @Test
    void longMessageAndCommandAttachmentsExceeding65535Utf8BytesRoundTrip() {
        ModuleExtensions extensions = new ModuleExtensions();
        registerAllDefaultHandlers(extensions, ItemCodec.BUKKIT);
        CommonAttachmentCodec attachmentCodec = codec(extensions);

        AttachmentIcon icon = AttachmentIcon.defaultIcon();
        LocalDateTime now = LocalDateTime.now();
        String longText = "a".repeat(70_000);

        CommonMessageAttachment msg = new CommonMessageAttachment(
                UUID.randomUUID(), "LongMsg", false, icon, now, null,
                Component.text(longText));
        assertInstanceOf(ByteArrayBinaryTag.class, msg.toNbt().get("message"));
        byte[] msgBytes = msg.serialize();
        CommonAttachment<?> decodedMsg = attachmentCodec.deserialize(
                AttachmentType.MESSAGE, msg.getId(), "LongMsg", false, msgBytes, icon, now, null);
        assertInstanceOf(CommonMessageAttachment.class, decodedMsg);
        assertEquals(longText, net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(((CommonMessageAttachment) decodedMsg).content().value()));

        CommonCommandAttachment cmd = new CommonCommandAttachment(
                UUID.randomUUID(), "LongCmd", false, icon, now, null, "say " + longText);
        assertInstanceOf(ByteArrayBinaryTag.class, cmd.toNbt().get("command"));
        byte[] cmdBytes = cmd.serialize();
        CommonAttachment<?> decodedCmd = attachmentCodec.deserialize(
                AttachmentType.COMMAND, cmd.getId(), "LongCmd", false, cmdBytes, icon, now, null);
        assertInstanceOf(CommonCommandAttachment.class, decodedCmd);
        assertEquals("say " + longText, ((CommonCommandAttachment) decodedCmd).content().value());
    }

    @Test
    void legacy8ByteCurrencyStartingWithGzipMagicDecodesAsDouble() {
        ModuleExtensions extensions = new ModuleExtensions();
        registerAllDefaultHandlers(extensions, ItemCodec.BUKKIT);
        CommonAttachmentCodec attachmentCodec = codec(extensions);

        byte[] trickyLegacyDouble = new byte[] { 0x1F, (byte) 0x8B, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00 };
        double expected = ByteBuffer.wrap(trickyLegacyDouble).getDouble();
        assertTrue(AttachmentNbt.looksLikeGzip(trickyLegacyDouble));
        assertTrue(Double.isFinite(expected) && expected > 0.0);

        assertEquals(0, BigDecimal.valueOf(expected)
                .compareTo(CommonCurrencyAttachment.decodePayload(trickyLegacyDouble).amount()));

        LocalDateTime now = LocalDateTime.now();
        CommonAttachment<?> decoded = attachmentCodec.deserialize(
                AttachmentType.CURRENCY, UUID.randomUUID(), "OldGold", false, trickyLegacyDouble,
                AttachmentIcon.defaultIcon(), now, null);
        assertInstanceOf(CommonCurrencyAttachment.class, decoded);
        assertEquals(0, BigDecimal.valueOf(expected)
                .compareTo(((CommonCurrencyAttachment) decoded).content().amount()));
    }

    @Test
    void legacyOversizedGzipItemPayloadFallsBackToItemCodec() throws Exception {
        // Build a valid GZIP NBT compound larger than AttachmentNbt.MAX_UNCOMPRESSED_BYTES (256 KiB)
        byte[] largeData = new byte[300_000];
        java.util.Arrays.fill(largeData, (byte) 42);
        CompoundBinaryTag largeTag = CompoundBinaryTag.builder()
                .putByteArray("legacy_shulker_data", largeData)
                .build();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        BinaryTagIO.writer().write(largeTag, out, BinaryTagIO.Compression.GZIP);
        byte[] oversizedLegacyGzip = out.toByteArray();

        assertTrue(AttachmentNbt.looksLikeGzip(oversizedLegacyGzip));
        assertThrows(IllegalArgumentException.class, () -> AttachmentNbt.fromGzipBytes(oversizedLegacyGzip));

        ItemStack expectedItem = Mockito.mock(ItemStack.class);
        java.util.concurrent.atomic.AtomicBoolean codecCalled = new java.util.concurrent.atomic.AtomicBoolean(false);
        ItemCodec stubCodec = new ItemCodec() {
            @Override
            public byte[] serialize(ItemStack item) {
                return oversizedLegacyGzip;
            }

            @Override
            public ItemStack deserialize(byte[] data) {
                assertArrayEquals(oversizedLegacyGzip, data);
                codecCalled.set(true);
                return expectedItem;
            }

            @Override
            public byte[] fallbackPreviewBytes() {
                return new byte[0];
            }
        };

        ModuleExtensions extensions = new ModuleExtensions();
        registerAllDefaultHandlers(extensions, stubCodec);
        CommonAttachmentCodec attachmentCodec = codec(extensions);

        LocalDateTime now = LocalDateTime.now();
        CommonAttachment<?> decoded = attachmentCodec.deserialize(
                AttachmentType.ITEM, UUID.randomUUID(), "BigShulker", false, oversizedLegacyGzip,
                AttachmentIcon.defaultIcon(), now, null);
        assertInstanceOf(ItemAttachment.class, decoded);
        assertTrue(codecCalled.get());
    }

    @Test
    void fromApiResolvesUnknownAttachmentThroughRegisteredHandler() {
        ModuleExtensions extensions = new ModuleExtensions();
        registerAllDefaultHandlers(extensions, ItemCodec.BUKKIT);
        CommonAttachmentCodec attachmentCodec = codec(extensions);

        CompoundBinaryTag payload = CompoundBinaryTag.builder()
                .putString("message", "Hello from NBT")
                .build();
        CommonUnknownAttachment nbtBuilt = CommonUnknownAttachment.fromNbt(
                UUID.randomUUID(), "NbtMsg", AttachmentType.MESSAGE, false, payload,
                AttachmentIcon.defaultIcon(), null, Duration.ofDays(3));
        assertFalse(nbtBuilt.canClaim());

        CommonAttachment<?> converted = attachmentCodec.fromApi(nbtBuilt);
        assertInstanceOf(CommonMessageAttachment.class, converted);
        assertTrue(converted.canClaim());
        assertEquals("Hello from NBT", net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(((CommonMessageAttachment) converted).content().value()));
    }

    @Test
    void legacyCurrencyWithCurrencyIdStartingWithGzipMagicDecodesCleanly() {
        ModuleExtensions extensions = new ModuleExtensions();
        registerAllDefaultHandlers(extensions, ItemCodec.BUKKIT);
        CommonAttachmentCodec attachmentCodec = codec(extensions);

        byte[] currencyIdBytes = "vault:default".getBytes(StandardCharsets.UTF_8);
        ByteBuffer buf = ByteBuffer.allocate(8 + 2 + currencyIdBytes.length);
        buf.put(new byte[] { 0x1F, (byte) 0x8B, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00 });
        buf.putShort((short) currencyIdBytes.length);
        buf.put(currencyIdBytes);
        byte[] legacyWithCurrency = buf.array();
        double expected = ByteBuffer.wrap(legacyWithCurrency, 0, 8).getDouble();

        var content = CommonCurrencyAttachment.decodePayload(legacyWithCurrency);
        assertEquals(0, BigDecimal.valueOf(expected).compareTo(content.amount()));
        assertNotNull(content.currency());
        assertEquals("vault:default", content.currency().asString());

        LocalDateTime now = LocalDateTime.now();
        CommonAttachment<?> decoded = attachmentCodec.deserialize(
                AttachmentType.CURRENCY, UUID.randomUUID(), "OldVault", false, legacyWithCurrency,
                AttachmentIcon.defaultIcon(), now, null);
        assertInstanceOf(CommonCurrencyAttachment.class, decoded);
        assertEquals("vault:default", ((CommonCurrencyAttachment) decoded).content().currency().asString());
    }

    @Test
    void fromApiPreservesRawLegacyUnknownAttachmentAndUnparseableNbtWithoutDataLoss() {
        ModuleExtensions extensions = new ModuleExtensions();
        registerAllDefaultHandlers(extensions, ItemCodec.BUKKIT);
        CommonAttachmentCodec attachmentCodec = codec(extensions);

        // 1. Raw legacy non-GZIP MessageAttachment captured while handler was disabled
        byte[] legacyMessageBytes = "Hello legacy".getBytes(StandardCharsets.UTF_8);
        CommonUnknownAttachment rawLegacyUnknown = CommonUnknownAttachment.fromRawBytes(
                UUID.randomUUID(), "LegacyNotice", AttachmentType.MESSAGE, false, legacyMessageBytes,
                AttachmentIcon.defaultIcon(), null, null);
        assertFalse(rawLegacyUnknown.isNbtBacked());

        CommonAttachment<?> resolved = attachmentCodec.fromApi(rawLegacyUnknown);
        assertInstanceOf(CommonMessageAttachment.class, resolved);
        assertEquals("Hello legacy", net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(((CommonMessageAttachment) resolved).content().value()));

        // 2. Unparseable future NBT on a built-in type stays CommonUnknownAttachment losslessly instead of throwing
        CompoundBinaryTag futureCurrencyTag = CompoundBinaryTag.builder()
                .putString("amount", "future-format")
                .build();
        CommonUnknownAttachment futureNbtUnknown = CommonUnknownAttachment.fromNbt(
                UUID.randomUUID(), "FutureCurrency", AttachmentType.CURRENCY, false, futureCurrencyTag,
                AttachmentIcon.defaultIcon(), null, null);
        CommonAttachment<?> preserved = attachmentCodec.fromApi(futureNbtUnknown);
        assertInstanceOf(CommonUnknownAttachment.class, preserved);
        assertEquals("future-format", preserved.toNbt().getString("amount"));
    }

    @Test
    void oversizedLegacyMessagePreservesFallbackBytesAcrossCloneForCodReturn() {
        String oversizedText = "m".repeat(300_000);
        byte[] legacyBytes = oversizedText.getBytes(StandardCharsets.UTF_8);

        CommonMessageAttachment loaded = CommonMessageAttachment.deserialize(
                UUID.randomUUID(), "HugeLegacyMsg", false, legacyBytes, AttachmentIcon.defaultIcon(),
                LocalDateTime.now(), null);
        CommonMessageAttachment cloned = loaded.create(false);
        byte[] reserialized = cloned.serialize();
        assertArrayEquals(legacyBytes, reserialized);

        CommonMessageAttachment reloaded = CommonMessageAttachment.deserialize(
                cloned.getId(), "HugeLegacyMsg", false, reserialized, AttachmentIcon.defaultIcon(),
                LocalDateTime.now(), null);
        assertEquals(oversizedText, net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(reloaded.content().value()));
    }

    @Test
    void messageAndCommandRejectMissingOrWrongTypedNbtTagsWhileAcceptingEmptyString() {
        ModuleExtensions extensions = new ModuleExtensions();
        registerAllDefaultHandlers(extensions, ItemCodec.BUKKIT);
        CommonAttachmentCodec attachmentCodec = codec(extensions);
        AttachmentIcon icon = AttachmentIcon.defaultIcon();
        LocalDateTime now = LocalDateTime.now();

        // Valid empty string tag is accepted
        byte[] emptyMessageBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putString("message", "").build());
        CommonAttachment<?> emptyMsg = attachmentCodec.deserialize(
                AttachmentType.MESSAGE, UUID.randomUUID(), "Empty", false, emptyMessageBytes, icon, now, null);
        assertInstanceOf(CommonMessageAttachment.class, emptyMsg);

        // Wrong tag type (int) or missing key must NOT silently become empty message; falls back to UnknownAttachment
        byte[] intMessageBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putInt("message", 42).build());
        CommonAttachment<?> intMsg = attachmentCodec.deserialize(
                AttachmentType.MESSAGE, UUID.randomUUID(), "BadInt", false, intMessageBytes, icon, now, null);
        assertInstanceOf(CommonUnknownAttachment.class, intMsg);
        assertArrayEquals(intMessageBytes, intMsg.serialize());

        byte[] missingMsgBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putString("other", "x").build());
        CommonAttachment<?> missingMsg = attachmentCodec.deserialize(
                AttachmentType.MESSAGE, UUID.randomUUID(), "Missing", false, missingMsgBytes, icon, now, null);
        assertInstanceOf(CommonUnknownAttachment.class, missingMsg);
        assertArrayEquals(missingMsgBytes, missingMsg.serialize());

        byte[] intCmdBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putInt("command", 7).build());
        CommonAttachment<?> intCmd = attachmentCodec.deserialize(
                AttachmentType.COMMAND, UUID.randomUUID(), "BadCmd", false, intCmdBytes, icon, now, null);
        assertInstanceOf(CommonUnknownAttachment.class, intCmd);
        assertArrayEquals(intCmdBytes, intCmd.serialize());
    }

    @Test
    void customAttachmentTypeWithBuiltinContentDelegatesToHandlerAndPreservesTypeAndContent() {
        ModuleExtensions extensions = new ModuleExtensions();
        CommonAttachmentCodec attachmentCodec = codec(extensions);
        AttachmentType customNoticeType = AttachmentType.of("thirdparty", "notice");

        // Verify ItemAttachment.itemStack() returns a defensive clone (not the same instance)
        ItemStack original = Mockito.mock(ItemStack.class);
        ItemStack copy1 = Mockito.mock(ItemStack.class);
        ItemStack copy2 = Mockito.mock(ItemStack.class);
        when(original.clone()).thenReturn(copy1);
        when(copy1.clone()).thenReturn(copy2);
        ItemAttachment itemAtt = new ItemAttachment(
                UUID.randomUUID(), "Item", false, AttachmentIcon.defaultIcon(), LocalDateTime.now(), null, original);
        assertSame(copy2, itemAtt.itemStack());
        assertNotSame(original, itemAtt.itemStack());

        MailItem mailItem = Mockito.mock(MailItem.class);
        Attachment<MessageContent> customAttachment = new Attachment<>() {
            @Override
            public AttachmentType type() {
                return customNoticeType;
            }

            @Override
            public String name() {
                return "Custom Notice";
            }

            @Override
            public Component displayName() {
                return Component.text("Custom Notice");
            }

            @Override
            public MailItem icon() {
                return mailItem;
            }

            @Override
            public MessageContent content() {
                return new MessageContent(Component.text("Special body"));
            }

            @Override
            public Duration expireDuration() {
                return null;
            }

            @Override
            public Component format() {
                return Component.text("Custom Notice");
            }
        };

        // 1. Without a registered handler: preserves custom type AND encoded message content in CommonUnknownAttachment
        CommonAttachment<?> unregistered = attachmentCodec.fromApi(customAttachment);
        assertInstanceOf(CommonUnknownAttachment.class, unregistered);
        assertEquals(customNoticeType, unregistered.getType());
        assertEquals("Special body", unregistered.toNbt().getString("message"));

        // 2. With a registered handler: routes to custom handler instead of coercing to built-in MessageAttachment
        java.util.concurrent.atomic.AtomicBoolean handlerInvoked = new java.util.concurrent.atomic.AtomicBoolean(false);
        extensions.registerAttachmentHandler(new AttachmentHandler() {
            @Override
            public AttachmentType type() {
                return customNoticeType;
            }

            @Override
            public Attachment<?> deserializeNbt(
                    UUID attId, String name, boolean received, CompoundBinaryTag tag,
                    MailItem preview, LocalDateTime recvTime, Duration exp) {
                handlerInvoked.set(true);
                return new CommonCommandAttachment(
                        attId, name, received, AttachmentIcon.fromNullable(preview),
                        recvTime, exp, "notice " + tag.getString("message"));
            }
        });
        CommonAttachment<?> handled = attachmentCodec.fromApi(customAttachment);
        assertTrue(handlerInvoked.get());
        assertInstanceOf(CommonCommandAttachment.class, handled);
        assertEquals("notice Special body", ((CommonCommandAttachment) handled).content().value());
    }

    @Test
    void invalidUtf8ByteArrayAndWrongTypedCurrencyTagFallBackToUnknownAttachment() {
        ModuleExtensions extensions = new ModuleExtensions();
        registerAllDefaultHandlers(extensions, ItemCodec.BUKKIT);
        CommonAttachmentCodec attachmentCodec = codec(extensions);
        AttachmentIcon icon = AttachmentIcon.defaultIcon();
        LocalDateTime now = LocalDateTime.now();

        byte[] invalidUtf8 = new byte[] { (byte) 0xC3, 0x28 };

        // Invalid UTF-8 in CommandAttachment ByteArrayBinaryTag must NOT silently replace with U+FFFD
        byte[] badCmdBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putByteArray("command", invalidUtf8).build());
        CommonAttachment<?> badCmd = attachmentCodec.deserialize(
                AttachmentType.COMMAND, UUID.randomUUID(), "BadUtf8Cmd", false, badCmdBytes, icon, now, null);
        assertInstanceOf(CommonUnknownAttachment.class, badCmd);
        assertArrayEquals(badCmdBytes, badCmd.serialize());

        // Invalid UTF-8 in MessageAttachment ByteArrayBinaryTag must NOT silently replace with U+FFFD
        byte[] badMsgBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putByteArray("message", invalidUtf8).build());
        CommonAttachment<?> badMsg = attachmentCodec.deserialize(
                AttachmentType.MESSAGE, UUID.randomUUID(), "BadUtf8Msg", false, badMsgBytes, icon, now, null);
        assertInstanceOf(CommonUnknownAttachment.class, badMsg);
        assertArrayEquals(badMsgBytes, badMsg.serialize());

        // Wrong-typed currency tag (IntBinaryTag) must NOT silently coerce to default currency (null)
        byte[] badCurrencyBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putString("amount", "10").putInt("currency", 42).build());
        CommonAttachment<?> badCurrency = attachmentCodec.deserialize(
                AttachmentType.CURRENCY, UUID.randomUUID(), "BadCurrencyTag", false, badCurrencyBytes, icon, now, null);
        assertInstanceOf(CommonUnknownAttachment.class, badCurrency);
        assertArrayEquals(badCurrencyBytes, badCurrency.serialize());
        assertThrows(IllegalArgumentException.class, () -> CommonCurrencyAttachment.decodePayload(badCurrencyBytes));

        // Missing currency key and empty string currency key remain accepted as default currency (null)
        byte[] missingCurrencyBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putString("amount", "10").build());
        CommonAttachment<?> okMissing = attachmentCodec.deserialize(
                AttachmentType.CURRENCY, UUID.randomUUID(), "OkDefault", false, missingCurrencyBytes, icon, now, null);
        assertInstanceOf(CommonCurrencyAttachment.class, okMissing);
        assertNull(((CommonCurrencyAttachment) okMissing).content().currency());

        byte[] emptyCurrencyBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putString("amount", "10").putString("currency", "").build());
        CommonAttachment<?> okEmpty = attachmentCodec.deserialize(
                AttachmentType.CURRENCY, UUID.randomUUID(), "OkEmpty", false, emptyCurrencyBytes, icon, now, null);
        assertInstanceOf(CommonCurrencyAttachment.class, okEmpty);
        assertNull(((CommonCurrencyAttachment) okEmpty).content().currency());

        // Scientific-notation amount exceeding MAX_PLAIN_AMOUNT_LENGTH falls back to CommonUnknownAttachment
        byte[] hugeAmountBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putString("amount", "1E10000").build());
        CommonAttachment<?> hugeCurrency = attachmentCodec.deserialize(
                AttachmentType.CURRENCY, UUID.randomUUID(), "HugeAmount", false, hugeAmountBytes, icon, now, null);
        assertInstanceOf(CommonUnknownAttachment.class, hugeCurrency);
        assertArrayEquals(hugeAmountBytes, hugeCurrency.serialize());
        assertThrows(IllegalArgumentException.class, () -> CommonCurrencyAttachment.decodePayload(hugeAmountBytes));

        // Amount at exact MAX_PLAIN_AMOUNT_LENGTH (1024 digits) is accepted
        String exactLimitAmount = "9".repeat(1024);
        byte[] exactLimitBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putString("amount", exactLimitAmount).build());
        CommonAttachment<?> okExact = attachmentCodec.deserialize(
                AttachmentType.CURRENCY, UUID.randomUUID(), "ExactLimit", false, exactLimitBytes, icon, now, null);
        assertInstanceOf(CommonCurrencyAttachment.class, okExact);
    }

    @Test
    void apiAttachmentAdapterWithCurrencyPinsCurrencyIdInContentAndNbt() {
        AttachmentHandler handler = Mockito.mock(AttachmentHandler.class);
        CurrencyId goldId = CurrencyId.parse("vault:gold");

        Attachment<CurrencyContent> raw = new Attachment<>() {
            @Override public AttachmentType type() { return AttachmentType.CURRENCY; }
            @Override public String name() { return "10 Coins"; }
            @Override public Component displayName() { return Component.text("10 Coins"); }
            @Override public CurrencyContent content() {
                return new CurrencyContent(BigDecimal.TEN, null);
            }
            @Override public MailItem icon() { return null; }
            @Override public Component format() { return Component.text("10 Coins"); }
            @Override public Duration expireDuration() { return null; }
        };

        CommonApiAttachmentAdapter<CurrencyContent> adapter = new CommonApiAttachmentAdapter<>(
                raw, handler, UUID.randomUUID(), "10 Coins", false,
                CommonCurrencyAttachment.encodeNbt(BigDecimal.TEN, null),
                AttachmentIcon.defaultIcon(), LocalDateTime.now(), null);

        CommonApiAttachmentAdapter<CurrencyContent> pinned = adapter.withCurrency(goldId);
        assertNotSame(adapter, pinned);
        assertEquals(goldId, pinned.content().currency());
        assertEquals("vault:gold", pinned.toNbt().getString("currency"));
    }
}
