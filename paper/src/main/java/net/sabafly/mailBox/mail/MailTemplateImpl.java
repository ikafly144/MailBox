package net.sabafly.mailBox.mail;

import lombok.Setter;
import net.sabafly.mailBox.MailBox;
import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.MailTemplate;
import net.sabafly.mailbox.api.model.MailTemplateDraft;
import net.sabafly.mailbox.api.model.MailUser;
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
import java.util.regex.Matcher;
import java.util.stream.Collectors;

@NullMarked
public class MailTemplateImpl implements Comparable<MailTemplateImpl>, MailTemplate {

    private final UUID id;
    @Setter
    private String subject;
    @Setter
    private String content;
    private List<IAttachment<?, ?>> attachments;
    @Setter
    private boolean autoSend;
    @Setter
    private MailUser sender;
    @Setter
    private @Nullable LocalDateTime startTime;
    @Setter
    private @Nullable LocalDateTime endTime;
    @Setter
    private @Nullable Duration interval;
    @Setter
    private @Nullable String permission;
    @Setter
    private double codPrice;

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
                template.codPrice);
    }

    public MailTemplateImpl(
            UUID id,
            String subject,
            String content,
            List<IAttachment<?, ?>> attachments,
            boolean autoSend,
            MailUser sender,
            @Nullable LocalDateTime startTime,
            @Nullable LocalDateTime endTime,
            @Nullable Duration interval,
            @Nullable String permission) {
        this(id, subject, content, attachments, autoSend, sender, startTime, endTime, interval, permission, 0.0);
    }

    public MailTemplateImpl(
            UUID id,
            String subject,
            String content,
            List<IAttachment<?, ?>> attachments,
            boolean autoSend,
            MailUser sender,
            @Nullable LocalDateTime startTime,
            @Nullable LocalDateTime endTime,
            @Nullable Duration interval,
            @Nullable String permission,
            double codPrice) {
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
    }

    public static MailTemplateImpl createNow(
            MailUser sender,
            String subject,
            String content,
            List<IAttachment<?, ?>> attachments) {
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
                0.0);
    }

    public static MailTemplateImpl fromDraft(MailTemplateDraft draft, MailUser defaultSender) {
        List<IAttachment<?, ?>> internal = draft.attachments().stream()
                .map(IAttachment::fromApi)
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
                draft.codPrice());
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
    public List<IAttachment<?, ?>> attachmentsInternal() {
        return attachments;
    }

    public void setAttachments(List<IAttachment<?, ?>> attachments) {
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

    public MailImpl createMail(MailUser receiver) {
        List<IAttachment<?, ?>> newAttachments = attachments.stream()
                .map(IAttachment::create)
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
                codPrice, codStatus, codExpiresAt);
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
                && Double.compare(this.codPrice, that.codPrice) == 0;
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, subject, content, attachments, autoSend, sender, startTime, endTime, interval,
                permission, codPrice);
    }

    @Override
    public String toString() {
        return "MailTemplateImpl[id=" + id + ", subject=" + subject + ", autoSend=" + autoSend + ", codPrice="
                + codPrice + ", sender=" + sender.key().asMinimalString() + ']';
    }
}
