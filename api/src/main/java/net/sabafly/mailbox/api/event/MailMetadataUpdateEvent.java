package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailMetadata;

import java.util.Objects;

/**
 * Fired when a mail's metadata is updated after delivery.
 */
public class MailMetadataUpdateEvent implements MailBoxEvent {

    private final Mail mail;
    private final MailMetadata previousMetadata;
    private final MailMetadata newMetadata;

    public MailMetadataUpdateEvent(Mail mail, MailMetadata previousMetadata, MailMetadata newMetadata) {
        this.mail = Objects.requireNonNull(mail, "mail");
        this.previousMetadata = Objects.requireNonNull(previousMetadata, "previousMetadata");
        this.newMetadata = Objects.requireNonNull(newMetadata, "newMetadata");
    }

    public Mail mail() {
        return mail;
    }

    public MailMetadata previousMetadata() {
        return previousMetadata;
    }

    public MailMetadata newMetadata() {
        return newMetadata;
    }
}
