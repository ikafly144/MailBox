package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.model.Mail;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.Objects;

/**
 * Fired before a player pays the Cash on Delivery (COD) amount for a mail.
 */
public class MailCodPayEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player payer;
    private final Mail mail;
    private final double price;
    private final double tax;
    private final double netAmount;
    private boolean cancelled;

    public MailCodPayEvent(Player payer, Mail mail, double price, double tax, double netAmount) {
        super(Bukkit.getServer() != null && !Bukkit.isPrimaryThread());
        this.payer = Objects.requireNonNull(payer, "payer");
        this.mail = Objects.requireNonNull(mail, "mail");
        this.price = price;
        this.tax = tax;
        this.netAmount = netAmount;
    }

    public Player payer() {
        return payer;
    }

    public Mail mail() {
        return mail;
    }

    public double price() {
        return price;
    }

    public double tax() {
        return tax;
    }

    public double netAmount() {
        return netAmount;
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
