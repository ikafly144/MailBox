package net.sabafly.mailbox.api.model;

import com.google.common.base.Preconditions;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * Immutable specification for creating a new {@link MailTemplate}.
 */
public record MailTemplateDraft(
        String subject,
        String content,
        @Nullable MailUser sender,
        List<Attachment<?>> attachments,
        boolean autoSend,
        @Nullable LocalDateTime startTime,
        @Nullable LocalDateTime endTime,
        @Nullable Duration interval,
        @Nullable String permission,
        double codPrice
) {

    public MailTemplateDraft(
            String subject,
            String content,
            @Nullable MailUser sender,
            List<Attachment<?>> attachments,
            boolean autoSend,
            @Nullable LocalDateTime startTime,
            @Nullable LocalDateTime endTime,
            @Nullable Duration interval,
            @Nullable String permission
    ) {
        this(subject, content, sender, attachments, autoSend, startTime, endTime, interval, permission, 0.0);
    }

    public MailTemplateDraft {
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(content, "content");
        Preconditions.checkArgument(!subject.isBlank(), "subject must not be blank");
        attachments = List.copyOf(Objects.requireNonNull(attachments, "attachments"));
        Preconditions.checkArgument(Double.isFinite(codPrice) && codPrice >= 0.0,
                "codPrice must be finite and >= 0: " + codPrice);
        if (codPrice > 0.0) {
            Preconditions.checkArgument(
                    attachments.stream().noneMatch(a -> a.type() == AttachmentType.VAULT_VALUE),
                    "COD mail template cannot contain Vault currency attachments"
            );
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private @Nullable String subject;
        private String content = "";
        private @Nullable MailUser sender;
        private final List<Attachment<?>> attachments = new ArrayList<>();
        private boolean autoSend = false;
        private @Nullable LocalDateTime startTime;
        private @Nullable LocalDateTime endTime;
        private @Nullable Duration interval;
        private @Nullable String permission;
        private double codPrice = 0.0;

        private Builder() {
        }

        public Builder subject(String subject) {
            this.subject = Objects.requireNonNull(subject, "subject");
            return this;
        }

        public Builder content(String content) {
            this.content = Objects.requireNonNull(content, "content");
            return this;
        }

        public Builder sender(@Nullable MailUser sender) {
            this.sender = sender;
            return this;
        }

        public Builder addAttachment(Attachment<?> attachment) {
            this.attachments.add(Objects.requireNonNull(attachment, "attachment"));
            return this;
        }

        public Builder attachments(Collection<? extends Attachment<?>> attachments) {
            this.attachments.clear();
            this.attachments.addAll(Objects.requireNonNull(attachments, "attachments"));
            return this;
        }

        public Builder autoSend(boolean autoSend) {
            this.autoSend = autoSend;
            return this;
        }

        public Builder startTime(@Nullable LocalDateTime startTime) {
            this.startTime = startTime;
            return this;
        }

        public Builder endTime(@Nullable LocalDateTime endTime) {
            this.endTime = endTime;
            return this;
        }

        public Builder interval(@Nullable Duration interval) {
            this.interval = interval;
            return this;
        }

        public Builder permission(@Nullable String permission) {
            this.permission = permission;
            return this;
        }

        public Builder codPrice(double codPrice) {
            this.codPrice = codPrice;
            return this;
        }

        public MailTemplateDraft build() {
            return new MailTemplateDraft(
                    Objects.requireNonNull(subject, "subject must be set"),
                    content,
                    sender,
                    attachments,
                    autoSend,
                    startTime,
                    endTime,
                    interval,
                    permission,
                    codPrice
            );
        }
    }
}
