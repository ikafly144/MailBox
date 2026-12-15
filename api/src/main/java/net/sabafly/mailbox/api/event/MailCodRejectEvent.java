package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.model.Mail;

import java.util.Objects;
import java.util.UUID;

/**
 * Fired before a player rejects a Cash on Delivery (COD) mail.
 */
public class MailCodRejectEvent implements CancellableEvent {

    private final UUID receiverId;
    private final Mail mail;
    private boolean cancelled;

    public MailCodRejectEvent(UUID receiverId, Mail mail) {
        this.receiverId = Objects.requireNonNull(receiverId, "receiverId");
        this.mail = Objects.requireNonNull(mail, "mail");
    }

    public UUID receiverId() {
        return receiverId;
    }

    public Mail mail() {
        return mail;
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
