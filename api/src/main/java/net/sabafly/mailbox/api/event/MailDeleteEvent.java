package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.model.Mail;

import java.util.Objects;

/**
 * Fired before a mail is deleted.
 */
public class MailDeleteEvent implements CancellableEvent {

    private final Mail mail;
    private boolean cancelled;

    public MailDeleteEvent(Mail mail) {
        this.mail = Objects.requireNonNull(mail, "mail");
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
