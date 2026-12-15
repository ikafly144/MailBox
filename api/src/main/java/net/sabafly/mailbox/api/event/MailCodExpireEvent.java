package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.model.Mail;

import java.util.Objects;

/**
 * Fired after a pending Cash on Delivery (COD) mail expires and is processed
 * for return.
 */
public class MailCodExpireEvent implements MailBoxEvent {

    private final Mail mail;

    public MailCodExpireEvent(Mail mail) {
        this.mail = Objects.requireNonNull(mail, "mail");
    }

    public Mail mail() {
        return mail;
    }
}
