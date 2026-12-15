package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.model.Mail;

import java.util.Objects;

/**
 * Fired when a mail's read state is changed.
 */
public class MailReadEvent implements MailBoxEvent {

    private final Mail mail;
    private final boolean newReadState;

    public MailReadEvent(Mail mail, boolean newReadState) {
        this.mail = Objects.requireNonNull(mail, "mail");
        this.newReadState = newReadState;
    }

    public Mail mail() {
        return mail;
    }

    public boolean newReadState() {
        return newReadState;
    }
}
