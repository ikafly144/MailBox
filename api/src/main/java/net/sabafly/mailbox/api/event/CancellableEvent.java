package net.sabafly.mailbox.api.event;

/**
 * A {@link MailBoxEvent} whose default action may be prevented by a listener.
 */
public interface CancellableEvent extends MailBoxEvent {

    boolean isCancelled();

    void setCancelled(boolean cancelled);
}
