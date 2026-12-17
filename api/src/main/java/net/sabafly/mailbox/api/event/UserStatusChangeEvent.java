package net.sabafly.mailbox.api.event;

import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.UserStatus;

import java.util.Objects;

/**
 * Fired before a {@link MailUser}'s lifecycle {@link UserStatus} changes
 * (for example, between {@link UserStatus#ACTIVE} and {@link UserStatus#DISABLED}).
 * Cancelling this event aborts the status transition.
 */
public class UserStatusChangeEvent implements CancellableEvent {

    private final MailUser user;
    private final UserStatus previousStatus;
    private final UserStatus newStatus;
    private boolean cancelled;

    public UserStatusChangeEvent(MailUser user, UserStatus previousStatus, UserStatus newStatus) {
        this.user = Objects.requireNonNull(user, "user");
        this.previousStatus = Objects.requireNonNull(previousStatus, "previousStatus");
        this.newStatus = Objects.requireNonNull(newStatus, "newStatus");
    }

    public MailUser user() {
        return user;
    }

    public UserStatus previousStatus() {
        return previousStatus;
    }

    public UserStatus newStatus() {
        return newStatus;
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
