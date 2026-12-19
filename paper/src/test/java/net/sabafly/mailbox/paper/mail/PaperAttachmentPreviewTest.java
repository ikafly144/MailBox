package net.sabafly.mailbox.paper.mail;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.attachment.MessageContent;
import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.api.storage.StoredAttachment;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.mail.attachments.CommonApiAttachmentAdapter;
import net.sabafly.mailbox.common.mail.attachments.CommonMessageAttachment;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.storage.PaperAttachmentCodec;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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
    void paperAttachmentCodecResolvesEmptyPreviewBytesToTypeDefault() {
        ItemStack defaultPaper = mock(ItemStack.class);
        when(defaultPaper.clone()).thenReturn(defaultPaper);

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
                    .thenReturn(defaultPaper);

            CommonAttachment<?> decoded = paperCodec.fromStoredAttachment(stored);
            assertInstanceOf(IAttachment.class, decoded);
            assertSame(defaultPaper, ((IAttachment<?, ?>) decoded).getPreviewItem());
            mockedPreview.verify(() -> PaperAttachmentPreview.defaultItemFor(AttachmentType.MESSAGE));
        }
    }

    @Test
    void paperAttachmentCodecFallsBackWhenItemCodecRejectsCommonDataVersionAbsentPreview() {
        ItemStack resolvedBook = mock(ItemStack.class);
        when(resolvedBook.clone()).thenReturn(resolvedBook);

        ItemCodec itemCodec = mock(ItemCodec.class);
        when(itemCodec.deserialize(any())).thenThrow(new IllegalArgumentException("DataVersion missing"));
        PaperAttachmentCodec paperCodec = new PaperAttachmentCodec(itemCodec);

        byte[] commonPreviewBytes = MailItem.of(Key.key("minecraft:book")).toGzipBytes();
        StoredAttachment stored = StoredAttachment.fromRawBytes(
                UUID.randomUUID(),
                AttachmentType.MESSAGE,
                "Cross-Platform Mail",
                commonPreviewBytes,
                "Legacy body".getBytes(),
                false,
                LocalDateTime.now(),
                null);

        try (var mockedPreview = Mockito.mockStatic(PaperAttachmentPreview.class)) {
            mockedPreview.when(() -> PaperAttachmentPreview.resolve(any(AttachmentIcon.class), eq(AttachmentType.MESSAGE)))
                    .thenReturn(resolvedBook);

            CommonAttachment<?> decoded = paperCodec.fromStoredAttachment(stored);
            assertInstanceOf(IAttachment.class, decoded);
            assertSame(resolvedBook, ((IAttachment<?, ?>) decoded).getPreviewItem());
            mockedPreview.verify(() -> PaperAttachmentPreview.resolve(any(AttachmentIcon.class), eq(AttachmentType.MESSAGE)));
        }
    }
}
