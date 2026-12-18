package net.sabafly.mailbox.api.extension;

import net.kyori.adventure.text.Component;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Platform-independent pluggable notification delivery channel registered via
 * {@link net.sabafly.mailbox.api.module.ModulePhase.Runtime#registerNotificationChannel(NotificationChannel)}.
 */
public interface NotificationChannel {

    /**
     * Maximum length of a normalized channel identifier (matches the
     * {@code VARCHAR(64)} persistence column for user notification preferences).
     */
    int MAX_ID_LENGTH = 64;

    /**
     * @return stable non-blank lowercase identifier up to {@value #MAX_ID_LENGTH}
     *         characters after trimming (e.g. {@code "chat"}, {@code "toast"}, {@code "discord"})
     */
    String id();

    /**
     * @return human-readable channel name displayed in UI and commands
     */
    Component displayName();

    /**
     * @return priority used for ordering channels in UI/lists (higher first)
     */
    default int priority() {
        return 0;
    }

    /**
     * @return {@code true} when this channel's underlying transport is currently usable
     */
    boolean isAvailable();

    /**
     * @return {@code true} if players receive notifications on this channel by default
     *         before explicitly configuring a preference
     */
    default boolean defaultEnabled() {
        return true;
    }

    /**
     * Delivers a single notification to a player.
     *
     * @param playerId     recipient player UUID
     * @param notification notification payload
     */
    void send(UUID playerId, MailNotification notification);

    /**
     * Delivers a batch of notifications (such as a login summary) to a player.
     *
     * @param playerId      recipient player UUID
     * @param notifications notification payloads
     */
    default void sendBatch(UUID playerId, List<MailNotification> notifications) {
        for (MailNotification notification : notifications) {
            send(playerId, notification);
        }
    }

    /**
     * Called when a player requests to enable this channel.
     *
     * @param context activation context
     * @return future resolving to the activation outcome
     */
    default CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
        return CompletableFuture.completedFuture(ActivationResult.activated());
    }

    /**
     * Optional hook invoked when a player disables this channel.
     *
     * @param playerId player UUID
     */
    default void onDisableForPlayer(UUID playerId) {
    }

    /**
     * Context passed to {@link #requestEnable(ActivationContext)}.
     */
    interface ActivationContext {

        /**
         * @return UUID of the player enabling this channel
         */
        UUID playerId();

        /**
         * Returns a platform-specific extension object (such as a UI navigator)
         * when available in the current invocation context.
         *
         * @param type expected extension class
         * @param <T>  extension type
         * @return optional extension instance
         */
        default <T> Optional<T> extension(Class<T> type) {
            return Optional.empty();
        }

        /**
         * Persists this channel as enabled for {@link #playerId()} after an
         * asynchronous or external registration flow finishes.
         *
         * @return {@code true} if activation was persisted, or {@code false} if
         *         this request was already invalidated
         */
        CompletableFuture<Boolean> completeActivation();
    }

    /**
     * Outcome of a {@link #requestEnable(ActivationContext)} invocation.
     *
     * @param status  activation status
     * @param message optional user-facing message
     */
    record ActivationResult(Status status, @Nullable Component message) {

        public enum Status {
            /** Channel is immediately enabled and persisted. */
            ACTIVATED,
            /** Registration flow started; channel will be enabled when {@link ActivationContext#completeActivation()} runs. */
            PENDING,
            /** Activation was rejected; player preference remains unchanged. */
            DENIED
        }

        public ActivationResult {
            Objects.requireNonNull(status, "status");
        }

        public static ActivationResult activated() {
            return new ActivationResult(Status.ACTIVATED, null);
        }

        public static ActivationResult activated(@Nullable Component message) {
            return new ActivationResult(Status.ACTIVATED, message);
        }

        public static ActivationResult pending(@Nullable Component message) {
            return new ActivationResult(Status.PENDING, message);
        }

        public static ActivationResult denied(@Nullable Component message) {
            return new ActivationResult(Status.DENIED, message);
        }
    }
}
