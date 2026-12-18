package net.sabafly.mailbox.paper.mail.attachments;

import net.kyori.adventure.nbt.BinaryTagIO;
import net.kyori.adventure.nbt.ByteArrayBinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.mail.IAttachment;
import net.sabafly.mailbox.paper.module.builtin.attachments.BuiltinAttachmentsModule;
import net.sabafly.mailbox.paper.module.extension.PaperAttachmentHandler;
import net.sabafly.mailbox.common.module.extension.ExtensionRegistration;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.api.attachment.AttachmentNbt;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.MailAttachment;
import net.sabafly.mailbox.api.attachment.NbtAttachmentContent;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.Mail;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class AttachmentModularizationTest {

    @Test
    void builtinHandlersRoundTripNbtAndFallbackToLegacyPayloads() {
        ModuleExtensions extensions = new ModuleExtensions();
        List<ExtensionRegistration> regs = BuiltinAttachmentsModule.registerDefaultHandlers(extensions);
        assertEquals(4, extensions.attachmentHandlers().size());

        ItemStack icon = Mockito.mock(ItemStack.class);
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
        IAttachment<?, ?> legacyItem = IAttachment.deserialize(
                AttachmentType.ITEM, id, "Diamond", false, legacyItemGzip, icon, now, null, stubCodec, extensions);
        assertInstanceOf(ItemAttachment.class, legacyItem);
        assertSame(diamond, ((ItemAttachment) legacyItem).itemStack());

        // Unified NBT ItemAttachment round-trip
        byte[] unifiedItemBytes = legacyItem.serialize(stubCodec);
        assertTrue(AttachmentNbt.fromGzipBytes(unifiedItemBytes).keySet().contains("item"));
        IAttachment<?, ?> unifiedItem = IAttachment.deserialize(
                AttachmentType.ITEM, id, "Diamond", false, unifiedItemBytes, icon, now, null, stubCodec, extensions);
        assertInstanceOf(ItemAttachment.class, unifiedItem);
        assertSame(diamond, ((ItemAttachment) unifiedItem).itemStack());

        // Command attachment: unified NBT + legacy UTF-8
        CommandAttachment cmd = new CommandAttachment(id, "Cmd", false, icon, now, Duration.ofHours(1), "say hi");
        byte[] cmdBytes = cmd.serialize();
        assertTrue(AttachmentNbt.looksLikeGzip(cmdBytes));
        IAttachment<?, ?> decodedCmd = IAttachment.deserialize(
                AttachmentType.COMMAND, id, "Cmd", false, cmdBytes, icon, now, Duration.ofHours(1), ItemCodec.BUKKIT, extensions);
        assertInstanceOf(CommandAttachment.class, decodedCmd);
        assertEquals("say hi", ((CommandAttachment) decodedCmd).content().value());

        IAttachment<?, ?> legacyCmd = IAttachment.deserialize(
                AttachmentType.COMMAND, id, "Cmd", false, "say legacy".getBytes(StandardCharsets.UTF_8),
                icon, now, null, ItemCodec.BUKKIT, extensions);
        assertEquals("say legacy", ((CommandAttachment) legacyCmd).content().value());

        // Message attachment: unified NBT + legacy UTF-8
        MessageAttachment msg = new MessageAttachment(id, "Msg", false, icon, now, null, Component.text("Hello"));
        byte[] msgBytes = msg.serialize();
        assertTrue(AttachmentNbt.looksLikeGzip(msgBytes));
        IAttachment<?, ?> decodedMsg = IAttachment.deserialize(
                AttachmentType.MESSAGE, id, "Msg", false, msgBytes, icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(MessageAttachment.class, decodedMsg);

        // Currency attachment: unified NBT + legacy 8-byte double preserving previewItem
        CurrencyAttachment cur = new CurrencyAttachment(
                id, "Cur", false, icon, now, null, new BigDecimal("123.45"), null);
        byte[] curBytes = cur.serialize();
        assertTrue(AttachmentNbt.looksLikeGzip(curBytes));
        IAttachment<?, ?> decodedCur = IAttachment.deserialize(
                AttachmentType.CURRENCY, id, "Cur", false, curBytes, icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(CurrencyAttachment.class, decodedCur);
        assertSame(icon, decodedCur.getPreviewItem());
        assertEquals(0, new BigDecimal("123.45").compareTo(((CurrencyAttachment) decodedCur).content().amount()));

        byte[] legacyDouble = ByteBuffer.allocate(8).putDouble(50.5).array();
        IAttachment<?, ?> legacyCur = IAttachment.deserialize(
                AttachmentType.CURRENCY, id, "LegacyCur", false, legacyDouble, icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(CurrencyAttachment.class, legacyCur);
        assertSame(icon, legacyCur.getPreviewItem());
        assertEquals(0, new BigDecimal("50.5").compareTo(((CurrencyAttachment) legacyCur).content().amount()));

        regs.forEach(ExtensionRegistration::unregister);
        assertTrue(extensions.attachmentHandlers().isEmpty());
    }

    @Test
    void unknownAttachmentPreservesRawBytesLosslesslyAndSupportsModuleHotRegistration() {
        ModuleExtensions extensions = new ModuleExtensions();
        ItemStack icon = Mockito.mock(ItemStack.class);
        UUID id = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now();

        AttachmentType voucherType = AttachmentType.of("myplugin", "voucher");
        CompoundBinaryTag payload = CompoundBinaryTag.builder()
                .putString("code", "VIP-2026")
                .putInt("uses", 3)
                .build();
        byte[] nbtBytes = AttachmentNbt.toGzipBytes(payload);

        // 1. Without registered handler -> UnknownAttachment preserves bytes & blocks claim
        IAttachment<?, ?> unknown = IAttachment.deserialize(
                voucherType, id, "VIP Voucher", false, nbtBytes, icon, now, Duration.ofDays(7), ItemCodec.BUKKIT, extensions);
        assertInstanceOf(UnknownAttachment.class, unknown);
        assertFalse(unknown.canOpen());
        assertFalse(unknown.canClaim());
        assertFalse(unknown.checkRequirement(Mockito.mock(Player.class)));
        assertArrayEquals(nbtBytes, unknown.serialize());
        assertEquals(payload, unknown.toNbt());
        assertInstanceOf(NbtAttachmentContent.class, unknown.content());
        assertThrows(UnsupportedOperationException.class, () -> unknown.apply(Mockito.mock(Player.class)));

        // Mail containing only UnknownAttachment is protected as unclaimed, but not claimable in UI
        Mail mailWithUnknown = Mockito.mock(Mail.class, Mockito.CALLS_REAL_METHODS);
        when(mailWithUnknown.codStatus()).thenReturn(CodStatus.NONE);
        when(mailWithUnknown.attachments()).thenReturn(List.<MailAttachment<?>>of(unknown));
        assertTrue(mailWithUnknown.hasUnclaimedAttachments());
        assertFalse(mailWithUnknown.hasClaimableAttachments());

        // Non-GZIP arbitrary bytes from an external system are also preserved verbatim
        byte[] opaqueBytes = new byte[] { 1, 2, 3, 4, 5 };
        IAttachment<?, ?> opaqueUnknown = IAttachment.deserialize(
                voucherType, id, "Opaque", false, opaqueBytes, icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(UnknownAttachment.class, opaqueUnknown);
        assertArrayEquals(opaqueBytes, opaqueUnknown.serialize());

        // 2. Registering a module handler decodes the same bytes into the module type
        ExtensionRegistration reg = extensions.registerAttachmentHandler(new PaperAttachmentHandler() {
            @Override
            public AttachmentType type() {
                return voucherType;
            }

            @Override
            public IAttachment<?, ?> deserializeNbt(
                    UUID attId, String name, boolean received, CompoundBinaryTag tag,
                    ItemStack preview, LocalDateTime recvTime, Duration exp, ItemCodec codec) {
                return new CommandAttachment(
                        attId, name, received, preview, recvTime, exp, "voucher redeem " + tag.getString("code"));
            }
        });

        IAttachment<?, ?> resolved = IAttachment.deserialize(
                voucherType, id, "VIP Voucher", false, nbtBytes, icon, now, Duration.ofDays(7), ItemCodec.BUKKIT, extensions);
        assertInstanceOf(CommandAttachment.class, resolved);
        assertTrue(resolved.canOpen());
        assertEquals("voucher redeem VIP-2026", ((CommandAttachment) resolved).content().value());

        // 3. Handler decode failure falls back losslessly to UnknownAttachment instead of crashing
        AttachmentType brokenType = AttachmentType.of("myplugin", "broken");
        extensions.registerAttachmentHandler(new PaperAttachmentHandler() {
            @Override
            public AttachmentType type() {
                return brokenType;
            }

            @Override
            public IAttachment<?, ?> deserializeNbt(
                    UUID attId, String name, boolean received, CompoundBinaryTag tag,
                    ItemStack preview, LocalDateTime recvTime, Duration exp, ItemCodec codec) {
                throw new IllegalStateException("corrupted payload");
            }
        });
        IAttachment<?, ?> fallback = IAttachment.deserialize(
                brokenType, id, "Broken", false, nbtBytes, icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(UnknownAttachment.class, fallback);
        assertArrayEquals(nbtBytes, fallback.serialize());

        // 4. Unregistering reverts cleanly to UnknownAttachment
        reg.unregister();
        IAttachment<?, ?> reverted = IAttachment.deserialize(
                voucherType, id, "VIP Voucher", false, nbtBytes, icon, now, Duration.ofDays(7), ItemCodec.BUKKIT, extensions);
        assertInstanceOf(UnknownAttachment.class, reverted);
        assertArrayEquals(nbtBytes, reverted.serialize());
    }

    @Test
    void hasClaimableAttachmentsExcludesClaimedMessageAttachments() {
        ItemStack icon = Mockito.mock(ItemStack.class);
        LocalDateTime now = LocalDateTime.now();

        MessageAttachment claimedMessage = new MessageAttachment(
                UUID.randomUUID(), "Notice", true, icon, now, Duration.ofDays(7),
                net.kyori.adventure.text.Component.text("Read me"));
        assertTrue(claimedMessage.canOpen());
        assertTrue(claimedMessage.claimed());

        Mail mailWithClaimedMessage = Mockito.mock(Mail.class, Mockito.CALLS_REAL_METHODS);
        when(mailWithClaimedMessage.codStatus()).thenReturn(CodStatus.NONE);
        when(mailWithClaimedMessage.attachments()).thenReturn(List.<MailAttachment<?>>of(claimedMessage));
        assertFalse(mailWithClaimedMessage.hasClaimableAttachments());

        MessageAttachment unclaimedMessage = new MessageAttachment(
                UUID.randomUUID(), "Notice", false, icon, now, Duration.ofDays(7),
                net.kyori.adventure.text.Component.text("Read me"));
        Mail mailWithUnclaimedMessage = Mockito.mock(Mail.class, Mockito.CALLS_REAL_METHODS);
        when(mailWithUnclaimedMessage.codStatus()).thenReturn(CodStatus.NONE);
        when(mailWithUnclaimedMessage.attachments()).thenReturn(List.<MailAttachment<?>>of(unclaimedMessage));
        assertTrue(mailWithUnclaimedMessage.hasClaimableAttachments());
    }

    @Test
    void longMessageAndCommandAttachmentsExceeding65535Utf8BytesRoundTrip() {
        ModuleExtensions extensions = new ModuleExtensions();
        BuiltinAttachmentsModule.registerDefaultHandlers(extensions);

        ItemStack icon = Mockito.mock(ItemStack.class);
        LocalDateTime now = LocalDateTime.now();
        String longText = "a".repeat(70_000);

        MessageAttachment msg = new MessageAttachment(
                UUID.randomUUID(), "LongMsg", false, icon, now, null,
                net.kyori.adventure.text.Component.text(longText));
        assertInstanceOf(ByteArrayBinaryTag.class, msg.toNbt().get("message"));
        byte[] msgBytes = msg.serialize();
        IAttachment<?, ?> decodedMsg = IAttachment.deserialize(
                AttachmentType.MESSAGE, msg.getId(), "LongMsg", false, msgBytes, icon, now, null,
                ItemCodec.BUKKIT, extensions);
        assertInstanceOf(MessageAttachment.class, decodedMsg);
        assertEquals(longText, net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(((MessageAttachment) decodedMsg).content().value()));

        CommandAttachment cmd = new CommandAttachment(
                UUID.randomUUID(), "LongCmd", false, icon, now, null, "say " + longText);
        assertInstanceOf(ByteArrayBinaryTag.class, cmd.toNbt().get("command"));
        byte[] cmdBytes = cmd.serialize();
        IAttachment<?, ?> decodedCmd = IAttachment.deserialize(
                AttachmentType.COMMAND, cmd.getId(), "LongCmd", false, cmdBytes, icon, now, null,
                ItemCodec.BUKKIT, extensions);
        assertInstanceOf(CommandAttachment.class, decodedCmd);
        assertEquals("say " + longText, ((CommandAttachment) decodedCmd).content().value());
    }

    @Test
    void legacy8ByteCurrencyStartingWithGzipMagicDecodesAsDouble() {
        ModuleExtensions extensions = new ModuleExtensions();
        BuiltinAttachmentsModule.registerDefaultHandlers(extensions);

        byte[] trickyLegacyDouble = new byte[] { 0x1F, (byte) 0x8B, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00 };
        double expected = java.nio.ByteBuffer.wrap(trickyLegacyDouble).getDouble();
        assertTrue(AttachmentNbt.looksLikeGzip(trickyLegacyDouble));
        assertTrue(Double.isFinite(expected) && expected > 0.0);

        assertEquals(0, java.math.BigDecimal.valueOf(expected)
                .compareTo(CurrencyAttachment.decodePayload(trickyLegacyDouble).amount()));

        ItemStack icon = Mockito.mock(ItemStack.class);
        LocalDateTime now = LocalDateTime.now();
        IAttachment<?, ?> decoded = IAttachment.deserialize(
                AttachmentType.CURRENCY, UUID.randomUUID(), "OldGold", false, trickyLegacyDouble,
                icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(CurrencyAttachment.class, decoded);
        assertEquals(0, java.math.BigDecimal.valueOf(expected)
                .compareTo(((CurrencyAttachment) decoded).content().amount()));
    }

    @Test
    void legacyOversizedGzipItemPayloadFallsBackToItemCodec() throws Exception {
        ModuleExtensions extensions = new ModuleExtensions();
        BuiltinAttachmentsModule.registerDefaultHandlers(extensions);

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

        ItemStack icon = Mockito.mock(ItemStack.class);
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

        LocalDateTime now = LocalDateTime.now();
        IAttachment<?, ?> decoded = IAttachment.deserialize(
                AttachmentType.ITEM, UUID.randomUUID(), "BigShulker", false, oversizedLegacyGzip,
                icon, now, null, stubCodec, extensions);
        assertInstanceOf(ItemAttachment.class, decoded);
        assertTrue(codecCalled.get());
    }

    @Test
    void fromApiResolvesUnknownAttachmentThroughRegisteredHandler() {
        ModuleExtensions extensions = new ModuleExtensions();
        BuiltinAttachmentsModule.registerDefaultHandlers(extensions);

        ItemStack icon = Mockito.mock(ItemStack.class);
        when(icon.clone()).thenReturn(icon);
        CompoundBinaryTag payload = CompoundBinaryTag.builder()
                .putString("message", "Hello from NBT")
                .build();
        UnknownAttachment nbtBuilt = UnknownAttachment.fromNbt(
                UUID.randomUUID(), "NbtMsg", AttachmentType.MESSAGE, false, payload, icon, null, Duration.ofDays(3));
        assertFalse(nbtBuilt.canClaim());

        IAttachment<?, ?> converted = IAttachment.fromApi(nbtBuilt, extensions);
        assertInstanceOf(MessageAttachment.class, converted);
        assertTrue(converted.canClaim());
        assertEquals("Hello from NBT", net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(((MessageAttachment) converted).content().value()));
    }

    @Test
    void legacyCurrencyWithCurrencyIdStartingWithGzipMagicDecodesCleanly() {
        ModuleExtensions extensions = new ModuleExtensions();
        BuiltinAttachmentsModule.registerDefaultHandlers(extensions);

        byte[] currencyIdBytes = "vault:default".getBytes(StandardCharsets.UTF_8);
        ByteBuffer buf = ByteBuffer.allocate(8 + 2 + currencyIdBytes.length);
        buf.put(new byte[] { 0x1F, (byte) 0x8B, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00 });
        buf.putShort((short) currencyIdBytes.length);
        buf.put(currencyIdBytes);
        byte[] legacyWithCurrency = buf.array();
        double expected = ByteBuffer.wrap(legacyWithCurrency, 0, 8).getDouble();

        var content = CurrencyAttachment.decodePayload(legacyWithCurrency);
        assertEquals(0, BigDecimal.valueOf(expected).compareTo(content.amount()));
        assertNotNull(content.currency());
        assertEquals("vault:default", content.currency().asString());

        ItemStack icon = Mockito.mock(ItemStack.class);
        LocalDateTime now = LocalDateTime.now();
        IAttachment<?, ?> decoded = IAttachment.deserialize(
                AttachmentType.CURRENCY, UUID.randomUUID(), "OldVault", false, legacyWithCurrency,
                icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(CurrencyAttachment.class, decoded);
        assertEquals("vault:default", ((CurrencyAttachment) decoded).content().currency().asString());
    }

    @Test
    void fromApiPreservesRawLegacyUnknownAttachmentAndUnparseableNbtWithoutDataLoss() {
        ModuleExtensions extensions = new ModuleExtensions();
        BuiltinAttachmentsModule.registerDefaultHandlers(extensions);

        ItemStack icon = Mockito.mock(ItemStack.class);
        when(icon.clone()).thenReturn(icon);

        // 1. Raw legacy non-GZIP MessageAttachment captured while handler was disabled
        byte[] legacyMessageBytes = "Hello legacy".getBytes(StandardCharsets.UTF_8);
        UnknownAttachment rawLegacyUnknown = UnknownAttachment.fromRawBytes(
                UUID.randomUUID(), "LegacyNotice", AttachmentType.MESSAGE, false, legacyMessageBytes, icon, null, null);
        assertFalse(rawLegacyUnknown.isNbtBacked());

        IAttachment<?, ?> resolved = IAttachment.fromApi(rawLegacyUnknown, extensions);
        assertInstanceOf(MessageAttachment.class, resolved);
        assertEquals("Hello legacy", net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(((MessageAttachment) resolved).content().value()));

        // 2. Unparseable future NBT on a built-in type stays UnknownAttachment losslessly instead of throwing
        CompoundBinaryTag futureCurrencyTag = CompoundBinaryTag.builder()
                .putString("amount", "future-format")
                .build();
        UnknownAttachment futureNbtUnknown = UnknownAttachment.fromNbt(
                UUID.randomUUID(), "FutureCurrency", AttachmentType.CURRENCY, false, futureCurrencyTag, icon, null, null);
        IAttachment<?, ?> preserved = IAttachment.fromApi(futureNbtUnknown, extensions);
        assertInstanceOf(UnknownAttachment.class, preserved);
        assertEquals("future-format", preserved.toNbt().getString("amount"));
    }

    @Test
    void oversizedLegacyMessagePreservesFallbackBytesAcrossCloneForCodReturn() {
        ItemStack icon = Mockito.mock(ItemStack.class);
        when(icon.clone()).thenReturn(icon);
        String oversizedText = "m".repeat(300_000);
        byte[] legacyBytes = oversizedText.getBytes(StandardCharsets.UTF_8);

        MessageAttachment loaded = MessageAttachment.deserialize(
                UUID.randomUUID(), "HugeLegacyMsg", false, legacyBytes, icon, LocalDateTime.now(), null);
        MessageAttachment cloned = loaded.create(false);
        byte[] reserialized = cloned.serialize();
        assertArrayEquals(legacyBytes, reserialized);

        MessageAttachment reloaded = MessageAttachment.deserialize(
                cloned.getId(), "HugeLegacyMsg", false, reserialized, icon, LocalDateTime.now(), null);
        assertEquals(oversizedText, net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(reloaded.content().value()));
    }

    @Test
    void messageAndCommandRejectMissingOrWrongTypedNbtTagsWhileAcceptingEmptyString() {
        ModuleExtensions extensions = new ModuleExtensions();
        BuiltinAttachmentsModule.registerDefaultHandlers(extensions);
        ItemStack icon = Mockito.mock(ItemStack.class);
        LocalDateTime now = LocalDateTime.now();

        // Valid empty string tag is accepted
        byte[] emptyMessageBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putString("message", "").build());
        IAttachment<?, ?> emptyMsg = IAttachment.deserialize(
                AttachmentType.MESSAGE, UUID.randomUUID(), "Empty", false, emptyMessageBytes,
                icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(MessageAttachment.class, emptyMsg);

        // Wrong tag type (int) or missing key must NOT silently become empty message; falls back to UnknownAttachment
        byte[] intMessageBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putInt("message", 42).build());
        IAttachment<?, ?> intMsg = IAttachment.deserialize(
                AttachmentType.MESSAGE, UUID.randomUUID(), "BadInt", false, intMessageBytes,
                icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(UnknownAttachment.class, intMsg);
        assertArrayEquals(intMessageBytes, intMsg.serialize());

        byte[] missingMsgBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putString("other", "x").build());
        IAttachment<?, ?> missingMsg = IAttachment.deserialize(
                AttachmentType.MESSAGE, UUID.randomUUID(), "Missing", false, missingMsgBytes,
                icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(UnknownAttachment.class, missingMsg);
        assertArrayEquals(missingMsgBytes, missingMsg.serialize());

        byte[] intCmdBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putInt("command", 7).build());
        IAttachment<?, ?> intCmd = IAttachment.deserialize(
                AttachmentType.COMMAND, UUID.randomUUID(), "BadCmd", false, intCmdBytes,
                icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(UnknownAttachment.class, intCmd);
        assertArrayEquals(intCmdBytes, intCmd.serialize());
    }

    @Test
    void customAttachmentTypeWithBuiltinContentDelegatesToHandlerAndPreservesTypeAndContent() {
        ModuleExtensions extensions = new ModuleExtensions();
        AttachmentType customNoticeType = AttachmentType.of("thirdparty", "notice");

        ItemStack icon = Mockito.mock(ItemStack.class);
        when(icon.clone()).thenReturn(icon);

        // Verify ItemAttachment.itemStack() returns a defensive clone (not the same instance)
        ItemStack original = Mockito.mock(ItemStack.class);
        ItemStack copy1 = Mockito.mock(ItemStack.class);
        ItemStack copy2 = Mockito.mock(ItemStack.class);
        when(original.clone()).thenReturn(copy1);
        when(copy1.clone()).thenReturn(copy2);
        ItemAttachment itemAtt = new ItemAttachment(
                UUID.randomUUID(), "Item", false, icon, LocalDateTime.now(), null, original);
        assertSame(copy2, itemAtt.itemStack());
        assertNotSame(original, itemAtt.itemStack());

        net.sabafly.mailbox.api.attachment.MailItem mailItem =
                Mockito.mock(net.sabafly.mailbox.api.attachment.MailItem.class);
        net.sabafly.mailbox.api.attachment.Attachment<net.sabafly.mailbox.api.attachment.MessageContent> customAttachment =
                new net.sabafly.mailbox.api.attachment.Attachment<>() {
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
                    public net.sabafly.mailbox.api.attachment.MailItem icon() {
                        return mailItem;
                    }

                    @Override
                    public net.sabafly.mailbox.api.attachment.MessageContent content() {
                        return new net.sabafly.mailbox.api.attachment.MessageContent(Component.text("Special body"));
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

        try (var mockedPaperItems = Mockito.mockStatic(net.sabafly.mailbox.api.paper.PaperMailItems.class)) {
            mockedPaperItems.when(() -> net.sabafly.mailbox.api.paper.PaperMailItems.toItemStack(mailItem))
                    .thenReturn(icon);

            // 1. Without a registered handler: preserves custom type AND encoded message content in UnknownAttachment
            IAttachment<?, ?> unregistered = IAttachment.fromApi(customAttachment, extensions);
            assertInstanceOf(UnknownAttachment.class, unregistered);
            assertEquals(customNoticeType, unregistered.getType());
            assertEquals("Special body", unregistered.toNbt().getString("message"));

            // 2. With a registered handler: routes to custom handler instead of coercing to built-in MessageAttachment
            java.util.concurrent.atomic.AtomicBoolean handlerInvoked = new java.util.concurrent.atomic.AtomicBoolean(false);
            extensions.registerAttachmentHandler(new PaperAttachmentHandler() {
                @Override
                public AttachmentType type() {
                    return customNoticeType;
                }

                @Override
                public IAttachment<?, ?> deserializeNbt(
                        UUID attId, String name, boolean received, CompoundBinaryTag tag,
                        ItemStack preview, LocalDateTime recvTime, Duration exp, ItemCodec codec) {
                    handlerInvoked.set(true);
                    return new CommandAttachment(
                            attId, name, received, preview, recvTime, exp, "notice " + tag.getString("message"));
                }
            });
            IAttachment<?, ?> handled = IAttachment.fromApi(customAttachment, extensions);
            assertTrue(handlerInvoked.get());
            assertInstanceOf(CommandAttachment.class, handled);
            assertEquals("notice Special body", ((CommandAttachment) handled).content().value());
        }
    }

    @Test
    void invalidUtf8ByteArrayAndWrongTypedCurrencyTagFallBackToUnknownAttachment() {
        ModuleExtensions extensions = new ModuleExtensions();
        BuiltinAttachmentsModule.registerDefaultHandlers(extensions);
        ItemStack icon = Mockito.mock(ItemStack.class);
        LocalDateTime now = LocalDateTime.now();

        byte[] invalidUtf8 = new byte[] { (byte) 0xC3, 0x28 };

        // Invalid UTF-8 in CommandAttachment ByteArrayBinaryTag must NOT silently replace with U+FFFD
        byte[] badCmdBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putByteArray("command", invalidUtf8).build());
        IAttachment<?, ?> badCmd = IAttachment.deserialize(
                AttachmentType.COMMAND, UUID.randomUUID(), "BadUtf8Cmd", false, badCmdBytes,
                icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(UnknownAttachment.class, badCmd);
        assertArrayEquals(badCmdBytes, badCmd.serialize());

        // Invalid UTF-8 in MessageAttachment ByteArrayBinaryTag must NOT silently replace with U+FFFD
        byte[] badMsgBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putByteArray("message", invalidUtf8).build());
        IAttachment<?, ?> badMsg = IAttachment.deserialize(
                AttachmentType.MESSAGE, UUID.randomUUID(), "BadUtf8Msg", false, badMsgBytes,
                icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(UnknownAttachment.class, badMsg);
        assertArrayEquals(badMsgBytes, badMsg.serialize());

        // Wrong-typed currency tag (IntBinaryTag) must NOT silently coerce to default currency (null)
        byte[] badCurrencyBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putString("amount", "10").putInt("currency", 42).build());
        IAttachment<?, ?> badCurrency = IAttachment.deserialize(
                AttachmentType.CURRENCY, UUID.randomUUID(), "BadCurrencyTag", false, badCurrencyBytes,
                icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(UnknownAttachment.class, badCurrency);
        assertArrayEquals(badCurrencyBytes, badCurrency.serialize());
        assertThrows(IllegalArgumentException.class, () -> CurrencyAttachment.decodePayload(badCurrencyBytes));

        // Missing currency key and empty string currency key remain accepted as default currency (null)
        byte[] missingCurrencyBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putString("amount", "10").build());
        IAttachment<?, ?> okMissing = IAttachment.deserialize(
                AttachmentType.CURRENCY, UUID.randomUUID(), "OkDefault", false, missingCurrencyBytes,
                icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(CurrencyAttachment.class, okMissing);
        assertNull(((CurrencyAttachment) okMissing).content().currency());

        byte[] emptyCurrencyBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putString("amount", "10").putString("currency", "").build());
        IAttachment<?, ?> okEmpty = IAttachment.deserialize(
                AttachmentType.CURRENCY, UUID.randomUUID(), "OkEmpty", false, emptyCurrencyBytes,
                icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(CurrencyAttachment.class, okEmpty);
        assertNull(((CurrencyAttachment) okEmpty).content().currency());

        // Scientific-notation amount exceeding MAX_PLAIN_AMOUNT_LENGTH falls back to UnknownAttachment
        byte[] hugeAmountBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putString("amount", "1E10000").build());
        IAttachment<?, ?> hugeCurrency = IAttachment.deserialize(
                AttachmentType.CURRENCY, UUID.randomUUID(), "HugeAmount", false, hugeAmountBytes,
                icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(UnknownAttachment.class, hugeCurrency);
        assertArrayEquals(hugeAmountBytes, hugeCurrency.serialize());
        assertThrows(IllegalArgumentException.class, () -> CurrencyAttachment.decodePayload(hugeAmountBytes));

        // Amount at exact MAX_PLAIN_AMOUNT_LENGTH (1024 digits) is accepted
        String exactLimitAmount = "9".repeat(1024);
        byte[] exactLimitBytes = AttachmentNbt.toGzipBytes(
                CompoundBinaryTag.builder().putString("amount", exactLimitAmount).build());
        IAttachment<?, ?> okExact = IAttachment.deserialize(
                AttachmentType.CURRENCY, UUID.randomUUID(), "ExactLimit", false, exactLimitBytes,
                icon, now, null, ItemCodec.BUKKIT, extensions);
        assertInstanceOf(CurrencyAttachment.class, okExact);
    }

    @Test
    void apiAttachmentAdapterWithCurrencyPinsCurrencyIdInContentAndNbt() {
        ItemStack icon = Mockito.mock(ItemStack.class);
        when(icon.clone()).thenReturn(icon);
        net.sabafly.mailbox.api.extension.AttachmentHandler handler =
                Mockito.mock(net.sabafly.mailbox.api.extension.AttachmentHandler.class);
        net.sabafly.mailbox.api.attachment.CurrencyId goldId =
                net.sabafly.mailbox.api.attachment.CurrencyId.parse("vault:gold");

        net.sabafly.mailbox.api.attachment.Attachment<net.sabafly.mailbox.api.attachment.CurrencyContent> raw =
                new net.sabafly.mailbox.api.attachment.Attachment<>() {
                    @Override public AttachmentType type() { return AttachmentType.CURRENCY; }
                    @Override public String name() { return "10 Coins"; }
                    @Override public Component displayName() { return Component.text("10 Coins"); }
                    @Override public net.sabafly.mailbox.api.attachment.CurrencyContent content() {
                        return new net.sabafly.mailbox.api.attachment.CurrencyContent(java.math.BigDecimal.TEN, null);
                    }
                    @Override public net.sabafly.mailbox.api.attachment.MailItem icon() { return null; }
                    @Override public Component format() { return Component.text("10 Coins"); }
                    @Override public Duration expireDuration() { return null; }
                };

        net.sabafly.mailbox.paper.mail.ApiAttachmentAdapter<net.sabafly.mailbox.api.attachment.CurrencyContent> adapter =
                new net.sabafly.mailbox.paper.mail.ApiAttachmentAdapter<>(
                        raw, handler, UUID.randomUUID(), "10 Coins", false,
                        CurrencyAttachment.encodeNbt(java.math.BigDecimal.TEN, null),
                        icon, LocalDateTime.now(), null);

        net.sabafly.mailbox.paper.mail.ApiAttachmentAdapter<net.sabafly.mailbox.api.attachment.CurrencyContent> pinned =
                adapter.withCurrency(goldId);
        assertNotSame(adapter, pinned);
        assertEquals(goldId, pinned.content().currency());
        assertEquals("vault:gold", pinned.toNbt().getString("currency"));
    }
}
