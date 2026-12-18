package net.sabafly.mailbox.common.mail;

import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailMetadataKeys;
import net.sabafly.mailbox.api.model.MailTemplate;
import net.sabafly.mailbox.api.model.MailTemplateDraft;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.common.MailBox;
import net.sabafly.mailbox.common.configuration.Config;
import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.stream.Collectors;

@NullMarked
public class MailTemplateImpl implements Comparable<MailTemplateImpl>, MailTemplate {

    private final UUID id;
    private String subject;
    private String content;
    private List<CommonAttachment<?>> attachments;
    private boolean autoSend;
    private MailUser sender;
    private @Nullable LocalDateTime startTime;
    private @Nullable LocalDateTime endTime;
    private @Nullable Duration interval;
    private @Nullable String permission;
    private double codPrice;
    private MailMetadata metadata;

    public MailTemplateImpl(MailTemplateImpl template) {
        this(
                template.id,
                template.subject,
                template.content,
                template.attachments,
                template.autoSend,
                template.sender,
                template.startTime,
                template.endTime,
                template.interval,
                template.permission,
                template.codPrice,
                template.metadata);
    }

    public MailTemplateImpl(
            UUID id,
            String subject,
            String content,
            List<? extends CommonAttachment<?>> attachments,
            boolean autoSend,
            MailUser sender,
            @Nullable LocalDateTime startTime,
            @Nullable LocalDateTime endTime,
            @Nullable Duration interval,
            @Nullable String permission) {
        this(id, subject, content, attachments, autoSend, sender, startTime, endTime, interval, permission, 0.0,
                MailMetadata.empty());
    }

    public MailTemplateImpl(
            UUID id,
            String subject,
            String content,
            List<? extends CommonAttachment<?>> attachments,
            boolean autoSend,
            MailUser sender,
            @Nullable LocalDateTime startTime,
            @Nullable LocalDateTime endTime,
            @Nullable Duration interval,
            @Nullable String permission,
            double codPrice) {
        this(id, subject, content, attachments, autoSend, sender, startTime, endTime, interval, permission, codPrice,
                MailMetadata.empty());
    }

    public MailTemplateImpl(
            UUID id,
            String subject,
            String content,
            List<? extends CommonAttachment<?>> attachments,
            boolean autoSend,
            MailUser sender,
            @Nullable LocalDateTime startTime,
            @Nullable LocalDateTime endTime,
            @Nullable Duration interval,
            @Nullable String permission,
            double codPrice,
            MailMetadata metadata) {
        this.id = Objects.requireNonNull(id, "id");
        this.subject = Objects.requireNonNull(subject, "subject");
        this.content = Objects.requireNonNull(content, "content");
        this.attachments = new ArrayList<>(Objects.requireNonNull(attachments, "attachments"));
        this.autoSend = autoSend;
        this.sender = Objects.requireNonNull(sender, "sender");
        this.startTime = startTime;
        this.endTime = endTime;
        this.interval = interval;
        this.permission = permission;
        this.codPrice = codPrice;
        this.metadata = Objects.requireNonNull(metadata, "metadata");
    }

    public static MailTemplateImpl createNow(
            MailUser sender,
            String subject,
            String content,
            List<? extends CommonAttachment<?>> attachments) {
        return new MailTemplateImpl(
                UUID.randomUUID(),
                subject,
                content,
                attachments,
                false,
                sender,
                null,
                null,
                null,
                null,
                0.0,
                MailMetadata.empty());
    }

    public static MailTemplateImpl fromDraft(
            MailTemplateDraft draft,
            MailUser defaultSender,
            Function<Attachment<?>, CommonAttachment<?>> attachmentConverter) {
        Objects.requireNonNull(draft, "draft");
        Objects.requireNonNull(defaultSender, "defaultSender");
        Objects.requireNonNull(attachmentConverter, "attachmentConverter");
        List<CommonAttachment<?>> internal = draft.attachments().stream()
                .map(attachmentConverter)
                .collect(Collectors.toCollection(ArrayList::new));
        return new MailTemplateImpl(
                UUID.randomUUID(),
                draft.subject(),
                draft.content(),
                internal,
                draft.autoSend(),
                draft.sender() != null ? draft.sender() : defaultSender,
                draft.startTime(),
                draft.endTime(),
                draft.interval(),
                draft.permission(),
                draft.codPrice(),
                draft.metadata());
    }

    @Override
    public UUID id() {
        return id;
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

    public void setAttachments(List<? extends CommonAttachment<?>> attachments) {
        this.attachments = new ArrayList<>(attachments);
    }

    @Override
    public boolean autoSend() {
        return autoSend;
    }

    @Override
    public @Nullable LocalDateTime startTime() {
        return startTime;
    }

    @Override
    public @Nullable LocalDateTime endTime() {
        return endTime;
    }

    @Override
    public @Nullable Duration interval() {
        return interval;
    }

    @ApiStatus.Internal
    public @Nullable Long intervalSeconds() {
        return Optional.ofNullable(interval).map(Duration::getSeconds).orElse(null);
    }

    @Override
    public @Nullable String permission() {
        return permission;
    }

    @Override
    public double codPrice() {
        return codPrice;
    }

    @Override
    public MailMetadata metadata() {
        return metadata;
    }


    public void setSubject(String subject) {
        this.subject = Objects.requireNonNull(subject, "subject");
    }

    public void setContent(String content) {
        this.content = Objects.requireNonNull(content, "content");
    }

    public void setAutoSend(boolean autoSend) {
        this.autoSend = autoSend;
    }

    public void setSender(MailUser sender) {
        this.sender = Objects.requireNonNull(sender, "sender");
    }

    public void setStartTime(@Nullable LocalDateTime startTime) {
        this.startTime = startTime;
    }

    public void setEndTime(@Nullable LocalDateTime endTime) {
        this.endTime = endTime;
    }

    public void setInterval(@Nullable Duration interval) {
        this.interval = interval;
    }

    public void setPermission(@Nullable String permission) {
        this.permission = permission;
    }

    public void setCodPrice(double codPrice) {
        this.codPrice = codPrice;
    }

    public void setMetadata(MailMetadata metadata) {
        this.metadata = Objects.requireNonNull(metadata, "metadata");
    }

    public MailImpl createMail(MailUser receiver) {
        return createMailWithMetadata(receiver, this.metadata);
    }

    public MailImpl createAutoSendMail(MailUser receiver, long intervalCount) {
        MailMetadata merged = this.metadata.toBuilder()
                .put(MailMetadataKeys.SOURCE, MailMetadataKeys.SOURCE_TEMPLATE_AUTO)
                .put(MailMetadataKeys.TEMPLATE_ID, id)
                .put(MailMetadataKeys.TEMPLATE_INTERVAL, intervalCount)
                .build();
        return createMailWithMetadata(receiver, merged);
    }

    private MailImpl createMailWithMetadata(MailUser receiver, MailMetadata mailMetadata) {
        List<CommonAttachment<?>> newAttachments = attachments.stream()
                .map(CommonAttachment::create)
                .collect(Collectors.toList());
        String dateFormat = MailBox.tryConfig()
                .map(c -> c.mail.dateFormat)
                .orElse(Config.MailConfig.DEFAULT_DATE_FORMAT);
        String formattedDate = LocalDateTime.now().format(DateTimeFormatter.ofPattern(dateFormat));
        String intervalStr = String.valueOf(intervalCount() + 1);
        String resolvedTitle = this.subject
                .replaceAll("\\{player}", Matcher.quoteReplacement(receiver.name()))
                .replaceAll("\\{interval}", intervalStr)
                .replaceAll("\\{date}", Matcher.quoteReplacement(formattedDate));
        String resolvedContent = this.content
                .replaceAll("\\{player}", Matcher.quoteReplacement(receiver.name()))
                .replaceAll("\\{interval}", intervalStr)
                .replaceAll("\\{date}", Matcher.quoteReplacement(formattedDate));
        CodStatus codStatus = codPrice > 0.0 ? CodStatus.PENDING : CodStatus.NONE;
        LocalDateTime codExpiresAt = codPrice > 0.0
                ? MailBox.tryConfig()
                        .map(c -> c.cod.getExpirationDuration())
                        .map(d -> LocalDateTime.now().plus(d))
                        .orElse(null)
                : null;
        return MailImpl.createFromTemplateNow(sender, receiver, resolvedTitle, resolvedContent, newAttachments,
                codPrice, codStatus, codExpiresAt, mailMetadata);
    }

    public long intervalCount() {
        if (this.interval == null || this.startTime == null) {
            return 0L;
        }
        return Duration.between(this.startTime, LocalDateTime.now()).dividedBy(this.interval);
    }

    @Override
    public int compareTo(MailTemplateImpl o) {
        return id.compareTo(o.id);
    }

    @Override
    public boolean equals(@Nullable Object obj) {
        if (obj == this)
            return true;
        if (!(obj instanceof MailTemplateImpl that))
            return false;
        return Objects.equals(this.id, that.id)
                && Objects.equals(this.subject, that.subject)
                && Objects.equals(this.content, that.content)
                && Objects.equals(this.attachments, that.attachments)
                && this.autoSend == that.autoSend
                && Objects.equals(this.sender, that.sender)
                && Objects.equals(this.startTime, that.startTime)
                && Objects.equals(this.endTime, that.endTime)
                && Objects.equals(this.interval, that.interval)
                && Objects.equals(this.permission, that.permission)
                && Double.compare(this.codPrice, that.codPrice) == 0
                && Objects.equals(this.metadata, that.metadata);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, subject, content, attachments, autoSend, sender, startTime, endTime, interval,
                permission, codPrice, metadata);
    }

    @Override
    public String toString() {
        return "MailTemplateImpl[id=" + id + ", subject=" + subject + ", autoSend=" + autoSend + ", codPrice="
                + codPrice + ", sender=" + sender.key().asMinimalString() + ']';
    }
}
