package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.model.Mail;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.Objects;

/**
 * Fired when a mail's read state is changed.
 */
public class MailReadEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Mail mail;
    private final boolean newReadState;

    public MailReadEvent(Mail mail, boolean newReadState) {
        super(Bukkit.getServer() != null && !Bukkit.isPrimaryThread());
        this.mail = Objects.requireNonNull(mail, "mail");
        this.newReadState = newReadState;
    }

    public Mail mail() {
        return mail;
    }

    public boolean newReadState() {
        return newReadState;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
