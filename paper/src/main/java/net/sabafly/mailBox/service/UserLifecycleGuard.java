package net.sabafly.mailBox.service;

import net.sabafly.mailbox.api.exception.MailException;
import org.jspecify.annotations.NullMarked;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Coordinates concurrent mail sends with user unregistration so that no new mail
 * (including COD mail) can be persisted for a user while unregistration is checking
 * pending CODs and deleting the user record.
 *
 * <p>Uses non-blocking futures for unregistration waiting so async worker pools never
 * block or deadlock waiting for in-flight operations.</p>
 */
@NullMarked
public final class UserLifecycleGuard {

    private static final class UserState {
        int activeSends;
        boolean unregistering;
        CompletableFuture<Void> drainFuture;
    }

    private final Map<UUID, UserState> states = new HashMap<>();

    public synchronized void acquireSend(UUID senderId, UUID receiverId) {
        Objects.requireNonNull(senderId, "senderId");
        Objects.requireNonNull(receiverId, "receiverId");
        UserState senderState = states.get(senderId);
        if (senderState != null && senderState.unregistering) {
            throw MailException.userDisabled("User is currently being unregistered: " + senderId);
        }
        UserState receiverState = states.get(receiverId);
        if (receiverState != null && receiverState.unregistering) {
            throw MailException.userDisabled("User is currently being unregistered: " + receiverId);
        }
        states.computeIfAbsent(senderId, _ -> new UserState()).activeSends++;
        if (!senderId.equals(receiverId)) {
            states.computeIfAbsent(receiverId, _ -> new UserState()).activeSends++;
        }
    }

    public synchronized void releaseSend(UUID senderId, UUID receiverId) {
        releaseSingle(senderId);
        if (!senderId.equals(receiverId)) {
            releaseSingle(receiverId);
        }
    }

    private void releaseSingle(UUID userId) {
        UserState state = states.get(userId);
        if (state == null) {
            return;
        }
        state.activeSends = Math.max(0, state.activeSends - 1);
        if (state.activeSends == 0) {
            CompletableFuture<Void> drain = state.drainFuture;
            if (drain != null) {
                state.drainFuture = null;
                drain.complete(null);
            }
            if (!state.unregistering) {
                states.remove(userId);
            }
        }
    }

    public synchronized CompletableFuture<Void> beginUnregister(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        UserState state = states.computeIfAbsent(userId, _ -> new UserState());
        if (state.unregistering) {
            return CompletableFuture.failedFuture(
                    MailException.codStateInvalid("User unregistration is already in progress: " + userId));
        }
        state.unregistering = true;
        if (state.activeSends == 0) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Void> drain = new CompletableFuture<>();
        state.drainFuture = drain;
        return drain;
    }

    public synchronized void endUnregister(UUID userId) {
        UserState state = states.get(userId);
        if (state == null) {
            return;
        }
        state.unregistering = false;
        CompletableFuture<Void> drain = state.drainFuture;
        if (drain != null) {
            state.drainFuture = null;
            drain.complete(null);
        }
        if (state.activeSends == 0) {
            states.remove(userId);
        }
    }
}
