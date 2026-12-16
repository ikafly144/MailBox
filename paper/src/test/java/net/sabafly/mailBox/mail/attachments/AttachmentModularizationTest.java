package net.sabafly.mailBox.mail.attachments;

import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailBox.database.ItemCodec;
import net.sabafly.mailBox.mail.IAttachment;
import net.sabafly.mailBox.module.builtin.attachments.BuiltinAttachmentsModule;
import net.sabafly.mailBox.module.extension.AttachmentHandler;
import net.sabafly.mailBox.module.extension.ExtensionRegistration;
import net.sabafly.mailBox.module.extension.ModuleExtensions;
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
        ExtensionRegistration reg = extensions.registerAttachmentHandler(new AttachmentHandler() {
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
        extensions.registerAttachmentHandler(new AttachmentHandler() {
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
}
