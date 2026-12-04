package net.sabafly.mailbox.api.model;

import com.google.common.base.Preconditions;
import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable specification for sending a new mail.
 */
public record MailDraft(
        MailUser sender,
        MailUser receiver,
        String subject,
        String content,
        List<Attachment<?>> attachments,
        boolean parsePlaceholders,
        double codPrice,
        @Nullable Duration codExpireDuration,
        MailMetadata metadata) {

    public MailDraft(
            MailUser sender,
            MailUser receiver,
            String subject,
            String content,
            List<Attachment<?>> attachments,
            boolean parsePlaceholders) {
        this(sender, receiver, subject, content, attachments, parsePlaceholders, 0.0, null, MailMetadata.empty());
    }

    public MailDraft(
            MailUser sender,
            MailUser receiver,
            String subject,
            String content,
            List<Attachment<?>> attachments,
            boolean parsePlaceholders,
            double codPrice,
            @Nullable Duration codExpireDuration) {
        this(sender, receiver, subject, content, attachments, parsePlaceholders, codPrice, codExpireDuration,
                MailMetadata.empty());
    }

    public MailDraft {
        Objects.requireNonNull(sender, "sender");
        Objects.requireNonNull(receiver, "receiver");
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(content, "content");
        Preconditions.checkArgument(!subject.isBlank(), "subject must not be blank");
        attachments = List.copyOf(Objects.requireNonNull(attachments, "attachments"));
        Preconditions.checkArgument(Double.isFinite(codPrice) && codPrice >= 0.0,
                "codPrice must be finite and >= 0: " + codPrice);
        if (codPrice > 0.0) {
            Preconditions.checkArgument(!attachments.isEmpty(), "COD mail must have at least one attachment");
            Preconditions.checkArgument(
                    attachments.stream().noneMatch(a -> a.type() == AttachmentType.VAULT_VALUE),
                    "COD mail cannot contain Vault currency attachments");
        }
        if (codExpireDuration != null) {
            Preconditions.checkArgument(!codExpireDuration.isZero() && !codExpireDuration.isNegative(),
                    "codExpireDuration must be positive: " + codExpireDuration);
        }
        Objects.requireNonNull(metadata, "metadata");
        metadata.keys().forEach(MailMetadataKeys::requireNotReserved);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private @Nullable MailUser sender;
        private @Nullable MailUser receiver;
        private @Nullable String subject;
        private String content = "";
        private final List<Attachment<?>> attachments = new ArrayList<>();
        private boolean parsePlaceholders = false;
        private double codPrice = 0.0;
        private @Nullable Duration codExpireDuration;
        private final MailMetadata.Builder metadataBuilder = MailMetadata.builder();

        private Builder() {
        }

        public Builder sender(MailUser sender) {
            this.sender = Objects.requireNonNull(sender, "sender");
            return this;
        }

        public Builder receiver(MailUser receiver) {
            this.receiver = Objects.requireNonNull(receiver, "receiver");
            return this;
        }

        public Builder subject(String subject) {
            this.subject = Objects.requireNonNull(subject, "subject");
            return this;
        }

        public Builder content(String content) {
            this.content = Objects.requireNonNull(content, "content");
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

        public Builder parsePlaceholders(boolean parsePlaceholders) {
            this.parsePlaceholders = parsePlaceholders;
            return this;
        }

        public Builder codPrice(double codPrice) {
            this.codPrice = codPrice;
            return this;
        }

        public Builder codExpireDuration(@Nullable Duration codExpireDuration) {
            this.codExpireDuration = codExpireDuration;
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

        public MailDraft build() {
            return new MailDraft(
                    Objects.requireNonNull(sender, "sender must be set"),
                    Objects.requireNonNull(receiver, "receiver must be set"),
                    Objects.requireNonNull(subject, "subject must be set"),
                    content,
                    attachments,
                    parsePlaceholders,
                    codPrice,
                    codExpireDuration,
                    metadataBuilder.build());
        }
    }
}
