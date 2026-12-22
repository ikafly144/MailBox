package net.sabafly.mailbox.paper.storage;

import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.storage.StoredAttachment;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.storage.AttachmentCodec;
import net.sabafly.mailbox.common.storage.StorageMapper;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.mail.IAttachment;
import net.sabafly.mailbox.paper.mail.PaperAttachmentPreview;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * Paper implementation of {@link AttachmentCodec} that serializes and deserializes
 * {@link IAttachment} instances using {@link ItemCodec}.
 */
@NullMarked
public final class PaperAttachmentCodec implements AttachmentCodec {

    public static final PaperAttachmentCodec DEFAULT = new PaperAttachmentCodec(ItemCodec.BUKKIT);
    public static final StorageMapper DEFAULT_MAPPER = new StorageMapper(DEFAULT);

    private final ItemCodec itemCodec;

    public PaperAttachmentCodec(ItemCodec itemCodec) {
        this.itemCodec = Objects.requireNonNull(itemCodec, "itemCodec");
    }

    public static StorageMapper mapper(ItemCodec itemCodec) {
        return new StorageMapper(new PaperAttachmentCodec(itemCodec));
    }

    public ItemCodec itemCodec() {
        return itemCodec;
    }

    @Override
    public StoredAttachment toStoredAttachment(CommonAttachment<?> attachment) {
        Objects.requireNonNull(attachment, "attachment");
        IAttachment<?, ?> paper = IAttachment.asPaper(attachment);
        byte[] previewBytes = itemCodec.serialize(paper.getPreviewItem());
        byte[] dataBytes = paper.serialize(itemCodec);
        return StoredAttachment.fromRawBytes(
                paper.getId(),
                paper.getType(),
                paper.getPlainName(),
                previewBytes,
                dataBytes,
                paper.opened(),
                paper.getReceivedTime(),
                paper.expireDuration());
    }

    @Override
    public CommonAttachment<?> fromStoredAttachment(StoredAttachment stored) {
        Objects.requireNonNull(stored, "stored");
        byte[] previewBytes = stored.previewItemBytes();
        ItemStack previewItem = resolvePreviewItem(previewBytes, stored.type());
        return IAttachment.deserialize(
                stored.type(),
                stored.id(),
                stored.displayName(),
                stored.received(),
                stored.toBlobBytes(),
                previewItem,
                stored.receiveTime(),
                stored.expireDuration(),
                itemCodec);
    }

    @Override
    public CommonAttachment<?> fromApi(Attachment<?> attachment) {
        return IAttachment.fromApi(attachment);
    }

    @Override
    public CommonAttachment<?> templateFromApi(Attachment<?> attachment) {
        return IAttachment.templateFromApi(attachment);
    }

    private ItemStack resolvePreviewItem(byte @Nullable [] previewBytes, net.sabafly.mailbox.api.attachment.AttachmentType type) {
        if (previewBytes == null || previewBytes.length == 0) {
            return PaperAttachmentPreview.defaultItemFor(type);
        }
        try {
            return itemCodec.deserialize(previewBytes);
        } catch (RuntimeException ignored) {
            try {
                MailItem mailItem = MailItem.fromGzipBytes(previewBytes);
                return PaperAttachmentPreview.resolve(AttachmentIcon.of(mailItem), type);
            } catch (RuntimeException fallbackIgnored) {
                return PaperAttachmentPreview.defaultItemFor(type);
            }
        }
    }
}
