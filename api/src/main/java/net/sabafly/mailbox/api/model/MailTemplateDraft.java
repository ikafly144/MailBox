package net.sabafly.mailbox.api.model;

import com.google.common.base.Preconditions;
import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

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
        double codPrice,
        MailMetadata metadata) {

    public MailTemplateDraft(
            String subject,
            String content,
            @Nullable MailUser sender,
            List<Attachment<?>> attachments,
            boolean autoSend,
            @Nullable LocalDateTime startTime,
            @Nullable LocalDateTime endTime,
            @Nullable Duration interval,
            @Nullable String permission) {
        this(subject, content, sender, attachments, autoSend, startTime, endTime, interval, permission, 0.0,
                MailMetadata.empty());
    }

    public MailTemplateDraft(
            String subject,
            String content,
            @Nullable MailUser sender,
            List<Attachment<?>> attachments,
            boolean autoSend,
            @Nullable LocalDateTime startTime,
            @Nullable LocalDateTime endTime,
            @Nullable Duration interval,
            @Nullable String permission,
            double codPrice) {
        this(subject, content, sender, attachments, autoSend, startTime, endTime, interval, permission, codPrice,
                MailMetadata.empty());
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
                    "COD mail template cannot contain Vault currency attachments");
        }
        Objects.requireNonNull(metadata, "metadata");
        metadata.keys().forEach(MailMetadataKeys::requireNotReserved);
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
        private final MailMetadata.Builder metadataBuilder = MailMetadata.builder();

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

        public Builder metadata(MailMetadata metadata) {
            Objects.requireNonNull(metadata, "metadata");
            metadata.keys().forEach(MailMetadataKeys::requireNotReserved);
            this.metadataBuilder.clear().putAll(metadata);
            return this;
        }

        public Builder metadata(Map<Key, String> entries) {
            Objects.requireNonNull(entries, "entries");
            entries.keySet().forEach(MailMetadataKeys::requireNotReserved);
            this.metadataBuilder.clear().putAll(entries);
            return this;
        }

        public Builder putMetadata(Key key, String value) {
            MailMetadataKeys.requireNotReserved(key);
            this.metadataBuilder.put(key, value);
            return this;
        }

        public Builder putMetadata(Key key, int value) {
            MailMetadataKeys.requireNotReserved(key);
            this.metadataBuilder.put(key, value);
            return this;
        }

        public Builder putMetadata(Key key, long value) {
            MailMetadataKeys.requireNotReserved(key);
            this.metadataBuilder.put(key, value);
            return this;
        }

        public Builder putMetadata(Key key, double value) {
            MailMetadataKeys.requireNotReserved(key);
            this.metadataBuilder.put(key, value);
            return this;
        }

        public Builder putMetadata(Key key, boolean value) {
            MailMetadataKeys.requireNotReserved(key);
            this.metadataBuilder.put(key, value);
            return this;
        }

        public Builder putMetadata(Key key, UUID value) {
            MailMetadataKeys.requireNotReserved(key);
            this.metadataBuilder.put(key, value);
            return this;
        }

        public Builder putAllMetadata(Map<Key, String> entries) {
            Objects.requireNonNull(entries, "entries");
            entries.keySet().forEach(MailMetadataKeys::requireNotReserved);
            this.metadataBuilder.putAll(entries);
            return this;
        }

        public Builder putAllMetadata(MailMetadata metadata) {
            Objects.requireNonNull(metadata, "metadata");
            metadata.keys().forEach(MailMetadataKeys::requireNotReserved);
            this.metadataBuilder.putAll(metadata);
            return this;
        }

        public Builder removeMetadata(Key key) {
            this.metadataBuilder.remove(key);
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
                    codPrice,
                    metadataBuilder.build());
        }
    }
}
