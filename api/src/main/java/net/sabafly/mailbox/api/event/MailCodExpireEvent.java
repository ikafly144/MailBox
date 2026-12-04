package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.model.Mail;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.Objects;

/**
 * Fired after a pending Cash on Delivery (COD) mail expires and is processed
 * for return.
 */
public class MailCodExpireEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Mail mail;

    public MailCodExpireEvent(Mail mail) {
        super(Bukkit.getServer() != null && !Bukkit.isPrimaryThread());
        this.mail = Objects.requireNonNull(mail, "mail");
    }

    public Mail mail() {
        return mail;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
