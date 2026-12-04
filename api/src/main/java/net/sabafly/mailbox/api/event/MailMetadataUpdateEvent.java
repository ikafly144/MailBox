package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailMetadata;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.Objects;

/**
 * Fired when a mail's metadata is updated after delivery.
 */
public class MailMetadataUpdateEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Mail mail;
    private final MailMetadata previousMetadata;
    private final MailMetadata newMetadata;

    public MailMetadataUpdateEvent(Mail mail, MailMetadata previousMetadata, MailMetadata newMetadata) {
        super(Bukkit.getServer() != null && !Bukkit.isPrimaryThread());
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

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
