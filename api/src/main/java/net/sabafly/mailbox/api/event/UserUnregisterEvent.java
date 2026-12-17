package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.model.MailUser;

import java.util.Objects;

/**
 * Fired before a {@link MailUser} is unregistered and permanently removed from MailBox.
 * Cancelling this event prevents deletion.
 */
public class UserUnregisterEvent implements CancellableEvent {

    private final MailUser user;
    private final boolean force;
    private boolean cancelled;

    public UserUnregisterEvent(MailUser user, boolean force) {
        this.user = Objects.requireNonNull(user, "user");
        this.force = force;
    }

    public MailUser user() {
        return user;
    }

    /**
     * @return {@code true} if the caller requested forced unregistration (returning
     *         any pending COD mails before deleting the user)
     */
    public boolean force() {
        return force;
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
