package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.model.MailDraft;
import org.bukkit.Bukkit;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.Objects;

/**
 * Fired before a mail is persisted and delivered to a recipient.
 */
public class MailSendEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final MailDraft draft;
    private boolean cancelled;

    public MailSendEvent(MailDraft draft) {
        super(Bukkit.getServer() != null && !Bukkit.isPrimaryThread());
        this.draft = Objects.requireNonNull(draft, "draft");
    }

    public MailDraft draft() {
        return draft;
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
