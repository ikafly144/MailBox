package net.sabafly.mailbox.paper.mail;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.attachment.MessageContent;
import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.api.paper.PaperMailItems;
import net.sabafly.mailbox.api.storage.StoredAttachment;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.mail.attachments.CommonApiAttachmentAdapter;
import net.sabafly.mailbox.common.mail.attachments.CommonMessageAttachment;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.storage.PaperAttachmentCodec;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaperAttachmentPreviewTest {

    @Test
    void iAttachmentFromApiResolvesDefaultIconForCommonMessageAndAdapter() {
        ItemStack defaultPaper = mock(ItemStack.class);
        when(defaultPaper.clone()).thenReturn(defaultPaper);

        try (var mockedPreview = Mockito.mockStatic(PaperAttachmentPreview.class)) {
            mockedPreview.when(() -> PaperAttachmentPreview.resolve(any(CommonAttachment.class)))
                    .thenReturn(defaultPaper);
            mockedPreview.when(() -> PaperAttachmentPreview.resolve(any(AttachmentIcon.class), any(AttachmentType.class)))
                    .thenReturn(defaultPaper);

            // #1: CommonMessageAttachment with AttachmentIcon.Default (icon() == null)
            CommonMessageAttachment msg = new CommonMessageAttachment(
                    "Note", false, AttachmentIcon.defaultIcon(),
                    LocalDateTime.now(), null, Component.text("Hello"));
            assertNull(msg.icon());

            IAttachment<?, ?> convertedMsg = IAttachment.fromApi(msg, null);
            assertSame(defaultPaper, convertedMsg.getPreviewItem());

            // #1: CommonApiAttachmentAdapter with AttachmentIcon.Default (icon() == null)
            AttachmentHandler handler = mock(AttachmentHandler.class);
            Attachment<MessageContent> raw = new Attachment<>() {
                @Override public AttachmentType type() { return AttachmentType.MESSAGE; }
                @Override public String name() { return "Adapted"; }
                @Override public Component displayName() { return Component.text("Adapted"); }
                @Override public MessageContent content() { return new MessageContent(Component.text("Body")); }
                @Override public MailItem icon() { return null; }
                @Override public Component format() { return Component.text("Body"); }
                @Override public Duration expireDuration() { return null; }
            };
            CommonApiAttachmentAdapter<MessageContent> adapter = new CommonApiAttachmentAdapter<>(
                    raw, handler, UUID.randomUUID(), "Adapted", false,
                    CommonMessageAttachment.encodeNbt(Component.text("Body")),
                    AttachmentIcon.defaultIcon(), LocalDateTime.now(), null);
            assertNull(adapter.icon());

            IAttachment<?, ?> convertedAdapter = IAttachment.fromApi(adapter, null);
            assertSame(defaultPaper, convertedAdapter.getPreviewItem());
        }
    }

    @Test
    void paperMailItemsResolvesMinimalIdCountWithoutDataVersion() {
        Material mockDiamond = mock(Material.class);
        when(mockDiamond.isItem()).thenReturn(true);
        when(mockDiamond.isAir()).thenReturn(false);

        ItemStack diamondFive = mock(ItemStack.class);
        when(diamondFive.getType()).thenReturn(mockDiamond);
        when(diamondFive.getAmount()).thenReturn(5);

        try (var mockedMaterial = Mockito.mockStatic(Material.class);
             var mockedItemStack = Mockito.mockStatic(ItemStack.class)) {
            mockedMaterial.when(() -> Material.matchMaterial("minecraft:diamond")).thenReturn(mockDiamond);
            mockedItemStack.when(() -> ItemStack.of(mockDiamond, 5)).thenReturn(diamondFive);
            mockedItemStack.when(() -> ItemStack.deserializeBytes(any()))
                    .thenThrow(new IllegalArgumentException("DataVersion required"));

            // #10: MailItem.of(Key, int) without DataVersion resolves cleanly via Material lookup
            MailItem minimal = MailItem.of(Key.key("minecraft:diamond"), 5);
            ItemStack result = PaperMailItems.toItemStack(minimal);
            assertSame(diamondFive, result);
            assertEquals(5, result.getAmount());
            mockedItemStack.verify(() -> ItemStack.of(mockDiamond, 5));
            mockedItemStack.verify(() -> ItemStack.deserializeBytes(any()), Mockito.never());
        }
    }

    @Test
    void paperAttachmentCodecResolvesEmptyPreviewBytesToTypeDefault() {
        ItemStack defaultEmerald = mock(ItemStack.class);
        when(defaultEmerald.clone()).thenReturn(defaultEmerald);

        ItemCodec itemCodec = mock(ItemCodec.class);
        PaperAttachmentCodec paperCodec = new PaperAttachmentCodec(itemCodec);

        StoredAttachment stored = StoredAttachment.fromRawBytes(
                UUID.randomUUID(),
                AttachmentType.MESSAGE,
                "Hello",
                new byte[0],
                CommonMessageAttachment.encodeNbt(Component.text("Body")).toString().getBytes(),
                false,
                LocalDateTime.now(),
                null);

        try (var mockedPreview = Mockito.mockStatic(PaperAttachmentPreview.class)) {
            mockedPreview.when(() -> PaperAttachmentPreview.defaultItemFor(AttachmentType.MESSAGE))
                    .thenReturn(defaultEmerald);

            CommonAttachment<?> decoded = paperCodec.fromStoredAttachment(stored);
            assertInstanceOf(IAttachment.class, decoded);
            assertSame(defaultEmerald, ((IAttachment<?, ?>) decoded).getPreviewItem());
            mockedPreview.verify(() -> PaperAttachmentPreview.defaultItemFor(AttachmentType.MESSAGE));
        }
    }
}
