package net.sabafly.mailbox.paper.storage;

import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.paper.mail.IAttachment;
import net.sabafly.mailbox.paper.mail.MailImpl;
import net.sabafly.mailbox.paper.mail.MailTemplateImpl;
import net.sabafly.mailbox.paper.mail.TemplateAnnouncementImpl;
import net.sabafly.mailbox.api.storage.StoredAttachment;
import net.sabafly.mailbox.api.storage.StoredMail;
import net.sabafly.mailbox.api.storage.StoredMailTemplate;
import net.sabafly.mailbox.api.storage.StoredTemplateAnnouncement;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Bidirectional mapper between platform-independent {@code mailbox-api} storage
 * records ({@link StoredMail}, {@link StoredAttachment}, etc.) and Paper
 * runtime domain implementations ({@link MailImpl}, {@link IAttachment}, etc.).
 */
@NullMarked
public final class StorageMapper {

    public static final StorageMapper DEFAULT = new StorageMapper(ItemCodec.BUKKIT);

    private final ItemCodec itemCodec;

    public StorageMapper(ItemCodec itemCodec) {
        this.itemCodec = Objects.requireNonNull(itemCodec, "itemCodec");
    }

    public ItemCodec itemCodec() {
        return itemCodec;
    }

    public StoredAttachment toStoredAttachment(IAttachment<?, ?> attachment) {
        Objects.requireNonNull(attachment, "attachment");
        byte[] previewBytes = itemCodec.serialize(attachment.getPreviewItem());
        byte[] dataBytes = attachment.serialize(itemCodec);
        return StoredAttachment.fromRawBytes(
                attachment.getId(),
                attachment.getType(),
                attachment.getPlainName(),
                previewBytes,
                dataBytes,
                attachment.opened(),
                attachment.getReceivedTime(),
                attachment.expireDuration());
    }

    public IAttachment<?, ?> fromStoredAttachment(StoredAttachment stored) {
        Objects.requireNonNull(stored, "stored");
        byte[] previewBytes = stored.previewItemBytes();
        if (previewBytes == null) {
            previewBytes = itemCodec.fallbackPreviewBytes();
        }
        ItemStack previewItem = itemCodec.deserialize(previewBytes);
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

    public List<StoredAttachment> toStoredAttachments(List<IAttachment<?, ?>> attachments) {
        if (attachments.isEmpty()) {
            return List.of();
        }
        List<StoredAttachment> list = new ArrayList<>(attachments.size());
        for (IAttachment<?, ?> attachment : attachments) {
            list.add(toStoredAttachment(attachment));
        }
        return list;
    }

    public List<IAttachment<?, ?>> fromStoredAttachments(List<StoredAttachment> stored) {
        if (stored.isEmpty()) {
            return new ArrayList<>();
        }
        List<IAttachment<?, ?>> list = new ArrayList<>(stored.size());
        for (StoredAttachment item : stored) {
            list.add(fromStoredAttachment(item));
        }
        return list;
    }

    public StoredMail toStoredMail(MailImpl mail) {
        Objects.requireNonNull(mail, "mail");
        return new StoredMail(
                mail.id(),
                mail.sender(),
                mail.receiver(),
                mail.subject(),
                mail.content(),
                toStoredAttachments(mail.attachmentsInternal()),
                mail.read(),
                mail.sentTime(),
                mail.codPrice(),
                mail.codStatus(),
                mail.codExpiresTime(),
                mail.codPaidTime(),
                mail.metadata());
    }

    public MailImpl fromStoredMail(StoredMail stored) {
        Objects.requireNonNull(stored, "stored");
        return new MailImpl(
                stored.id(),
                stored.sender(),
                stored.receiver(),
                stored.subject(),
                stored.content(),
                fromStoredAttachments(stored.attachments()),
                stored.read(),
                stored.sentAt(),
                stored.codPrice(),
                stored.codStatus(),
                stored.codExpiresAt(),
                stored.codPaidAt(),
                stored.metadata());
    }

    public List<MailImpl> fromStoredMails(List<StoredMail> storedMails) {
        if (storedMails.isEmpty()) {
            return List.of();
        }
        List<MailImpl> list = new ArrayList<>(storedMails.size());
        for (StoredMail stored : storedMails) {
            list.add(fromStoredMail(stored));
        }
        return list;
    }

    public StoredMailTemplate toStoredTemplate(MailTemplateImpl template) {
        Objects.requireNonNull(template, "template");
        return new StoredMailTemplate(
                template.id(),
                template.subject(),
                template.content(),
                toStoredAttachments(template.attachmentsInternal()),
                template.autoSend(),
                template.sender(),
                template.startTime(),
                template.endTime(),
                template.interval(),
                template.permission(),
                template.codPrice(),
                template.metadata());
    }

    public MailTemplateImpl fromStoredTemplate(StoredMailTemplate stored) {
        Objects.requireNonNull(stored, "stored");
        return new MailTemplateImpl(
                stored.id(),
                stored.subject(),
                stored.content(),
                fromStoredAttachments(stored.attachments()),
                stored.autoSend(),
                stored.sender(),
                stored.startTime(),
                stored.endTime(),
                stored.interval(),
                stored.permission(),
                stored.codPrice(),
                stored.metadata());
    }

    public List<MailTemplateImpl> fromStoredTemplates(List<StoredMailTemplate> storedTemplates) {
        if (storedTemplates.isEmpty()) {
            return List.of();
        }
        List<MailTemplateImpl> list = new ArrayList<>(storedTemplates.size());
        for (StoredMailTemplate stored : storedTemplates) {
            list.add(fromStoredTemplate(stored));
        }
        return list;
    }

    public StoredTemplateAnnouncement toStoredAnnouncement(TemplateAnnouncementImpl announcement) {
        Objects.requireNonNull(announcement, "announcement");
        return new StoredTemplateAnnouncement(
                announcement.id(),
                announcement.templateId(),
                announcement.subject(),
                announcement.content(),
                announcement.sender(),
                toStoredAttachments(announcement.attachmentsInternal()),
                announcement.codPrice(),
                announcement.metadata(),
                announcement.announcedAt(),
                announcement.endAt(),
                announcement.cancelledAt(),
                announcement.deliveredCount());
    }

    public TemplateAnnouncementImpl fromStoredAnnouncement(StoredTemplateAnnouncement stored) {
        Objects.requireNonNull(stored, "stored");
        return new TemplateAnnouncementImpl(
                stored.id(),
                stored.templateId(),
                stored.subject(),
                stored.content(),
                stored.sender(),
                fromStoredAttachments(stored.attachments()),
                stored.codPrice(),
                stored.metadata(),
                stored.announcedAt(),
                stored.endAt(),
                stored.cancelledAt(),
                stored.deliveredCount());
    }

    public List<TemplateAnnouncementImpl> fromStoredAnnouncements(List<StoredTemplateAnnouncement> storedList) {
        if (storedList.isEmpty()) {
            return List.of();
        }
        List<TemplateAnnouncementImpl> list = new ArrayList<>(storedList.size());
        for (StoredTemplateAnnouncement stored : storedList) {
            list.add(fromStoredAnnouncement(stored));
        }
        return list;
    }
}
