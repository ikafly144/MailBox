package net.sabafly.mailbox.common.service;

import net.sabafly.mailbox.api.exception.MailException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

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
 * block or deadlock waiting for in-flight operations, and tracks ownership tokens so
 * failed or stale unregistration attempts cannot release another operation's guard.</p>
 */
@NullMarked
public final class UserLifecycleGuard {

    public record UnregisterTicket(long token, CompletableFuture<Void> ready) {
    }

    private static final class UserState {
        int activeSends;
        long unregisterToken;
        @Nullable CompletableFuture<Void> drainFuture;
    }

    private final Map<UUID, UserState> states = new HashMap<>();
    private long nextToken = 1L;

    public synchronized void acquireSend(UUID senderId, UUID receiverId) {
        Objects.requireNonNull(senderId, "senderId");
        Objects.requireNonNull(receiverId, "receiverId");
        UserState senderState = states.get(senderId);
        if (senderState != null && senderState.unregisterToken != 0L) {
            throw MailException.userDisabled("User is currently being unregistered: " + senderId);
        }
        UserState receiverState = states.get(receiverId);
        if (receiverState != null && receiverState.unregisterToken != 0L) {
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
            if (state.unregisterToken == 0L) {
                states.remove(userId);
            }
        }
    }

    public synchronized UnregisterTicket beginUnregister(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        UserState state = states.computeIfAbsent(userId, _ -> new UserState());
        if (state.unregisterToken != 0L) {
            throw MailException.codStateInvalid("User unregistration is already in progress: " + userId);
        }
        long token = nextToken++;
        if (token == 0L) {
            token = nextToken++;
        }
        state.unregisterToken = token;
        if (state.activeSends == 0) {
            return new UnregisterTicket(token, CompletableFuture.completedFuture(null));
        }
        CompletableFuture<Void> drain = new CompletableFuture<>();
        state.drainFuture = drain;
        return new UnregisterTicket(token, drain);
    }

    public synchronized void endUnregister(UUID userId, long token) {
        if (token == 0L) {
            return;
        }
        UserState state = states.get(userId);
        if (state == null || state.unregisterToken != token) {
            return;
        }
        state.unregisterToken = 0L;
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
