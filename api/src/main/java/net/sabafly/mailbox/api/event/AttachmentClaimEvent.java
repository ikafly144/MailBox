package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.attachment.MailAttachment;
import net.sabafly.mailbox.api.model.Mail;

import java.util.Objects;
import java.util.UUID;

/**
 * Fired before a player claims an attachment from a mail.
 */
public class AttachmentClaimEvent implements CancellableEvent {

    private final UUID playerId;
    private final Mail mail;
    private final MailAttachment<?> attachment;
    private boolean cancelled;

    public AttachmentClaimEvent(UUID playerId, Mail mail, MailAttachment<?> attachment) {
        this.playerId = Objects.requireNonNull(playerId, "playerId");
        this.mail = Objects.requireNonNull(mail, "mail");
        this.attachment = Objects.requireNonNull(attachment, "attachment");
    }

    public UUID playerId() {
        return playerId;
    }

    public Mail mail() {
        return mail;
    }

    public MailAttachment<?> attachment() {
        return attachment;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }
}
