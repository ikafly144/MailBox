package net.sabafly.mailbox.common.mail;

import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailMetadataKeys;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.TemplateAnnouncement;
import net.sabafly.mailbox.common.MailBox;
import net.sabafly.mailbox.common.configuration.Config;
import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.stream.Collectors;

@NullMarked
public class TemplateAnnouncementImpl implements TemplateAnnouncement {

    private final UUID id;
    private final @Nullable UUID templateId;
    private final String subject;
    private final String content;
    private final MailUser sender;
    private final List<CommonAttachment<?>> attachments;
    private final double codPrice;
    private final MailMetadata metadata;
    private final LocalDateTime announcedAt;
    private final @Nullable LocalDateTime endAt;
    private final @Nullable LocalDateTime cancelledAt;
    private final long deliveredCount;

    public TemplateAnnouncementImpl(
            UUID id,
            @Nullable UUID templateId,
            String subject,
            String content,
            MailUser sender,
            List<? extends CommonAttachment<?>> attachments,
            double codPrice,
            MailMetadata metadata,
            LocalDateTime announcedAt,
            @Nullable LocalDateTime endAt,
            @Nullable LocalDateTime cancelledAt,
            long deliveredCount) {
        this.id = Objects.requireNonNull(id, "id");
        this.templateId = templateId;
        this.subject = Objects.requireNonNull(subject, "subject");
        this.content = Objects.requireNonNull(content, "content");
        this.sender = Objects.requireNonNull(sender, "sender");
        this.attachments = new ArrayList<>(Objects.requireNonNull(attachments, "attachments"));
        this.codPrice = codPrice;
        this.metadata = Objects.requireNonNull(metadata, "metadata");
        this.announcedAt = Objects.requireNonNull(announcedAt, "announcedAt");
        this.endAt = endAt;
        this.cancelledAt = cancelledAt;
        this.deliveredCount = Math.max(0L, deliveredCount);
    }

    public static TemplateAnnouncementImpl fromTemplate(
            MailTemplateImpl template,
            LocalDateTime announcedAt,
            @Nullable LocalDateTime endAt) {
        Objects.requireNonNull(template, "template");
        Objects.requireNonNull(announcedAt, "announcedAt");
        List<CommonAttachment<?>> snapshotAttachments = template.attachmentsInternal().stream()
                .map(CommonAttachment::create)
                .collect(Collectors.toCollection(ArrayList::new));
        return new TemplateAnnouncementImpl(
                UUID.randomUUID(),
                template.id(),
                template.subject(),
                template.content(),
                template.sender(),
                snapshotAttachments,
                template.codPrice(),
                template.metadata(),
                announcedAt,
                endAt,
                null,
                0L);
    }

    public TemplateAnnouncementImpl withDeliveredCount(long newDeliveredCount) {
        return new TemplateAnnouncementImpl(
                id,
                templateId,
                subject,
                content,
                sender,
                attachments,
                codPrice,
                metadata,
                announcedAt,
                endAt,
                cancelledAt,
                newDeliveredCount);
    }

    public MailImpl createMail(MailUser receiver) {
        Objects.requireNonNull(receiver, "receiver");
        List<CommonAttachment<?>> newAttachments = attachments.stream()
                .map(CommonAttachment::create)
                .collect(Collectors.toList());
        String dateFormat = MailBox.tryConfig()
                .map(c -> c.mail.dateFormat)
                .orElse(Config.MailConfig.DEFAULT_DATE_FORMAT);
        String formattedDate = LocalDateTime.now().format(DateTimeFormatter.ofPattern(dateFormat));
        String resolvedSubject = this.subject
                .replaceAll("\\{player}", Matcher.quoteReplacement(receiver.name()))
                .replaceAll("\\{interval}", "1")
                .replaceAll("\\{date}", Matcher.quoteReplacement(formattedDate));
        String resolvedContent = this.content
                .replaceAll("\\{player}", Matcher.quoteReplacement(receiver.name()))
                .replaceAll("\\{interval}", "1")
                .replaceAll("\\{date}", Matcher.quoteReplacement(formattedDate));
        CodStatus codStatus = codPrice > 0.0 ? CodStatus.PENDING : CodStatus.NONE;
        LocalDateTime codExpiresAt = codPrice > 0.0
                ? MailBox.tryConfig()
                        .map(c -> c.cod.getExpirationDuration())
                        .map(d -> LocalDateTime.now().plus(d))
                        .orElse(null)
                : null;
        MailMetadata.Builder metaBuilder = this.metadata.toBuilder()
                .put(MailMetadataKeys.SOURCE, MailMetadataKeys.SOURCE_TEMPLATE_ANNOUNCE)
                .put(MailMetadataKeys.ANNOUNCEMENT_ID, id);
        if (templateId != null) {
            metaBuilder.put(MailMetadataKeys.TEMPLATE_ID, templateId);
        }
        return MailImpl.createFromTemplateNow(
                sender,
                receiver,
                resolvedSubject,
                resolvedContent,
                newAttachments,
                codPrice,
                codStatus,
                codExpiresAt,
                metaBuilder.build());
    }

    @Override
    public UUID id() {
        return id;
    }

    @Override
    public @Nullable UUID templateId() {
        return templateId;
    }

    @Override
    public String subject() {
        return subject;
    }

    @Override
    public String content() {
        return content;
    }

    @Override
    public MailUser sender() {
        return sender;
    }

    @Override
    public List<Attachment<?>> attachments() {
        return List.copyOf(attachments);
    }

    @ApiStatus.Internal
    public List<CommonAttachment<?>> attachmentsInternal() {
        return attachments;
    }

    @Override
    public double codPrice() {
        return codPrice;
    }

    @Override
    public MailMetadata metadata() {
        return metadata;
    }

    @Override
    public LocalDateTime announcedAt() {
        return announcedAt;
    }

    @Override
    public @Nullable LocalDateTime endAt() {
        return endAt;
    }

    @Override
    public @Nullable LocalDateTime cancelledAt() {
        return cancelledAt;
    }

    @Override
    public long deliveredCount() {
        return deliveredCount;
    }

    @Override
    public boolean equals(@Nullable Object obj) {
        if (obj == this) {
            return true;
        }
        if (!(obj instanceof TemplateAnnouncementImpl that)) {
            return false;
        }
        return Objects.equals(this.id, that.id)
                && Objects.equals(this.templateId, that.templateId)
                && Objects.equals(this.subject, that.subject)
                && Objects.equals(this.content, that.content)
                && Objects.equals(this.sender, that.sender)
                && Objects.equals(this.attachments, that.attachments)
                && Double.compare(this.codPrice, that.codPrice) == 0
                && Objects.equals(this.metadata, that.metadata)
                && Objects.equals(this.announcedAt, that.announcedAt)
                && Objects.equals(this.endAt, that.endAt)
                && Objects.equals(this.cancelledAt, that.cancelledAt)
                && this.deliveredCount == that.deliveredCount;
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, templateId, subject, content, sender, attachments, codPrice, metadata,
                announcedAt, endAt, cancelledAt, deliveredCount);
    }

    @Override
    public String toString() {
        return "TemplateAnnouncementImpl[id=" + id + ", templateId=" + templateId + ", subject=" + subject
                + ", announcedAt=" + announcedAt + ", endAt=" + endAt + ", cancelledAt=" + cancelledAt
                + ", deliveredCount=" + deliveredCount + "]";
    }
}
