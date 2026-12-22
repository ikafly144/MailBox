package net.sabafly.mailbox.paper.ui.compose;

import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@NullMarked
public final class ComposeState {

    private String recipientInput;
    private String subject;
    private String content;
    private String codPriceInput;
    private final List<CommonAttachment<?>> attachments;
    private final boolean templateMode;
    private final boolean adminSystemMode;
    private final @Nullable UUID replyToMailId;
    private @Nullable Component errorMessage;

    public ComposeState(
            String recipientInput,
            String subject,
            String content,
            List<CommonAttachment<?>> attachments,
            boolean templateMode) {
        this(recipientInput, subject, content, attachments, templateMode, null, false);
    }

    public ComposeState(
            String recipientInput,
            String subject,
            String content,
            List<CommonAttachment<?>> attachments,
            boolean templateMode,
            @Nullable UUID replyToMailId) {
        this(recipientInput, subject, content, attachments, templateMode, replyToMailId, false);
    }

    public ComposeState(
            String recipientInput,
            String subject,
            String content,
            List<CommonAttachment<?>> attachments,
            boolean templateMode,
            @Nullable UUID replyToMailId,
            boolean adminSystemMode) {
        this.recipientInput = Objects.requireNonNullElse(recipientInput, "");
        this.subject = Objects.requireNonNullElse(subject, "");
        this.content = Objects.requireNonNullElse(content, "");
        this.codPriceInput = "";
        this.attachments = new ArrayList<>(Objects.requireNonNull(attachments, "attachments"));
        this.templateMode = templateMode;
        this.replyToMailId = replyToMailId;
        this.adminSystemMode = adminSystemMode;
    }

    public String recipientInput() {
        return recipientInput;
    }

    public void setRecipientInput(String recipientInput) {
        this.recipientInput = Objects.requireNonNullElse(recipientInput, "");
    }

    public String subject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = Objects.requireNonNullElse(subject, "");
    }

    public String content() {
        return content;
    }

    public void setContent(String content) {
        this.content = Objects.requireNonNullElse(content, "");
    }

    public String codPriceInput() {
        return codPriceInput;
    }

    public void setCodPriceInput(String codPriceInput) {
        this.codPriceInput = Objects.requireNonNullElse(codPriceInput, "");
    }

    public List<CommonAttachment<?>> attachments() {
        return attachments;
    }

    public boolean templateMode() {
        return templateMode;
    }

    public boolean adminSystemMode() {
        return adminSystemMode;
    }

    public @Nullable UUID replyToMailId() {
        return replyToMailId;
    }

    public @Nullable Component errorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(@Nullable Component errorMessage) {
        this.errorMessage = errorMessage;
    }
}
