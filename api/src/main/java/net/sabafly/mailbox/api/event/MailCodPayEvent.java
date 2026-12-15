package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.model.Mail;

import java.util.Objects;
import java.util.UUID;

/**
 * Fired before a player pays the Cash on Delivery (COD) amount for a mail.
 */
public class MailCodPayEvent implements CancellableEvent {

    private final UUID payerId;
    private final Mail mail;
    private final double price;
    private final double tax;
    private final double netAmount;
    private boolean cancelled;

    public MailCodPayEvent(UUID payerId, Mail mail, double price, double tax, double netAmount) {
        this.payerId = Objects.requireNonNull(payerId, "payerId");
        this.mail = Objects.requireNonNull(mail, "mail");
        this.price = price;
        this.tax = tax;
        this.netAmount = netAmount;
    }

    public UUID payerId() {
        return payerId;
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
}
