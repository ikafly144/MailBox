package net.sabafly.mailbox.paper.mail;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.MailAttachment;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.attachment.MessageContent;
import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.api.storage.StoredAttachment;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.mail.attachments.CommonApiAttachmentAdapter;
import net.sabafly.mailbox.common.mail.attachments.CommonMessageAttachment;
import net.sabafly.mailbox.common.storage.CommonAttachmentCodec;
import net.sabafly.mailbox.paper.TestStorageMappers;
import net.sabafly.mailbox.paper.database.ItemCodec;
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
    void resolveHandlesDefaultIconForCommonMessageAdapterAndMailAttachment() {
        ItemStack defaultPaper = mock(ItemStack.class);
        when(defaultPaper.clone()).thenReturn(defaultPaper);

        try (var mockedPreview = Mockito.mockStatic(PaperAttachmentPreview.class, Mockito.CALLS_REAL_METHODS)) {
            mockedPreview.when(() -> PaperAttachmentPreview.defaultItemFor(AttachmentType.MESSAGE))
                    .thenReturn(defaultPaper);

            // CommonMessageAttachment with AttachmentIcon.Default (icon() == null)
            CommonMessageAttachment msg = new CommonMessageAttachment(
                    "Note", false, AttachmentIcon.defaultIcon(),
                    LocalDateTime.now(), null, Component.text("Hello"));
            assertNull(msg.icon());
            assertSame(defaultPaper, PaperAttachmentPreview.resolve(msg));

            // CommonApiAttachmentAdapter with AttachmentIcon.Default (icon() == null)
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
            assertSame(defaultPaper, PaperAttachmentPreview.resolve(adapter));

            // Plain MailAttachment (not CommonAttachment) with null icon
            MailAttachment<?> plainApi = mock(MailAttachment.class);
            when(plainApi.icon()).thenReturn(null);
            when(plainApi.type()).thenReturn(AttachmentType.MESSAGE);
            assertSame(defaultPaper, PaperAttachmentPreview.resolve(plainApi));
        }
    }

    @Test
    void commonAttachmentCodecResolvesEmptyPreviewBytesToTypeDefault() {
        ItemStack defaultPaper = mock(ItemStack.class);
        when(defaultPaper.clone()).thenReturn(defaultPaper);

        ItemCodec itemCodec = mock(ItemCodec.class);
        CommonAttachmentCodec codec = TestStorageMappers.codec(itemCodec);

        StoredAttachment stored = StoredAttachment.fromRawBytes(
                UUID.randomUUID(),
                AttachmentType.MESSAGE,
                "Hello",
                new byte[0],
                CommonMessageAttachment.encodeNbt(Component.text("Body")).toString().getBytes(),
                false,
                LocalDateTime.now(),
                null);

        CommonAttachment<?> decoded = codec.fromStoredAttachment(stored);
        assertInstanceOf(CommonMessageAttachment.class, decoded);
        assertEquals(AttachmentIcon.defaultIcon(), decoded.attachmentIcon());

        try (var mockedPreview = Mockito.mockStatic(PaperAttachmentPreview.class, Mockito.CALLS_REAL_METHODS)) {
            mockedPreview.when(() -> PaperAttachmentPreview.defaultItemFor(AttachmentType.MESSAGE))
                    .thenReturn(defaultPaper);
            assertSame(defaultPaper, PaperAttachmentPreview.resolve(decoded));
            mockedPreview.verify(() -> PaperAttachmentPreview.defaultItemFor(AttachmentType.MESSAGE));
        }
    }

    @Test
    void commonAttachmentCodecPreservesCrossPlatformItemIconAndResolvesPreview() {
        ItemStack resolvedBook = mock(ItemStack.class);
        when(resolvedBook.clone()).thenReturn(resolvedBook);

        ItemCodec itemCodec = mock(ItemCodec.class);
        CommonAttachmentCodec codec = TestStorageMappers.codec(itemCodec);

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

        CommonAttachment<?> decoded = codec.fromStoredAttachment(stored);
        assertInstanceOf(CommonMessageAttachment.class, decoded);
        assertInstanceOf(AttachmentIcon.Custom.class, decoded.attachmentIcon());

        try (var mockedPreview = Mockito.mockStatic(PaperAttachmentPreview.class, Mockito.CALLS_REAL_METHODS)) {
            mockedPreview.when(() -> PaperAttachmentPreview.resolve(any(AttachmentIcon.class), eq(AttachmentType.MESSAGE)))
                    .thenReturn(resolvedBook);
            assertSame(resolvedBook, PaperAttachmentPreview.resolve(decoded));
            mockedPreview.verify(() -> PaperAttachmentPreview.resolve(any(AttachmentIcon.class), eq(AttachmentType.MESSAGE)));
        }
    }
}
