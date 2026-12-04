package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.model.Mail;
import org.bukkit.Bukkit;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.Objects;

/**
 * Fired before a mail is deleted.
 */
public class MailDeleteEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Mail mail;
    private boolean cancelled;

    public MailDeleteEvent(Mail mail) {
        super(Bukkit.getServer() != null && !Bukkit.isPrimaryThread());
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

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
