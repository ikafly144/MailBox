package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.attachment.MailAttachment;
import net.sabafly.mailbox.api.model.Mail;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.Objects;

/**
 * Fired before a player claims an attachment from a mail.
 */
public class AttachmentClaimEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;
    private final Mail mail;
    private final MailAttachment<?> attachment;
    private boolean cancelled;

    public AttachmentClaimEvent(Player player, Mail mail, MailAttachment<?> attachment) {
        super(Bukkit.getServer() != null && !Bukkit.isPrimaryThread());
        this.player = Objects.requireNonNull(player, "player");
        this.mail = Objects.requireNonNull(mail, "mail");
        this.attachment = Objects.requireNonNull(attachment, "attachment");
    }

    public Player player() {
        return player;
    }

    public Mail mail() {
        return mail;
    }

    public MailAttachment<?> attachment() {
        return attachment;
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
