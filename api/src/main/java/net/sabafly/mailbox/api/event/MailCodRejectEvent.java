package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.model.Mail;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.Objects;

/**
 * Fired before a player rejects a Cash on Delivery (COD) mail.
 */
public class MailCodRejectEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player receiver;
    private final Mail mail;
    private boolean cancelled;

    public MailCodRejectEvent(Player receiver, Mail mail) {
        super(Bukkit.getServer() != null && !Bukkit.isPrimaryThread());
        this.receiver = Objects.requireNonNull(receiver, "receiver");
        this.mail = Objects.requireNonNull(mail, "mail");
    }

    public Player receiver() {
        return receiver;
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
