package net.sabafly.mailbox.paper.notification;

import net.sabafly.mailbox.api.extension.MailNotification;

import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Pluggable notification delivery channel registered into
 * {@link net.sabafly.mailbox.paper.module.extension.ModuleExtensions}.
 * <p>
 * Channels declare a stable {@link #id()}, whether they are enabled by default
 * for players without an explicit preference ({@link #defaultEnabled()}), and
 * may optionally intercept player activation via
 * {@link #requestEnable(ActivationContext)} to run custom opt-in or external
 * linking flows.
 */
@NullMarked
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
     * Delivers a single notification to an online player.
     */
    void send(Player player, MailNotification notification);

    /**
     * Delivers a batch of notifications (such as a login summary) to an online player.
     * Defaults to calling {@link #send(Player, MailNotification)} for each entry.
     */
    default void sendBatch(Player player, List<MailNotification> notifications) {
        for (MailNotification notification : notifications) {
            send(player, notification);
        }
    }

    /**
     * Called when a player requests to enable this channel.
     * <p>
     * Implementations may immediately approve ({@link ActivationResult#activated()}),
     * reject ({@link ActivationResult#denied(Component)}), or start an asynchronous
     * registration flow ({@link ActivationResult#pending(Component)}) and invoke
     * {@link ActivationContext#completeActivation()} once external setup finishes.
     */
    default CompletableFuture<ActivationResult> requestEnable(ActivationContext context) {
        return CompletableFuture.completedFuture(ActivationResult.activated());
    }

    /**
     * Optional hook invoked when a player disables this channel.
     */
    default void onDisableForPlayer(Player player) {
    }

    /**
     * Context passed to {@link #requestEnable(ActivationContext)}.
     */
    interface ActivationContext {
        Player player();

        /**
         * Present when triggered from a dialog UI so a channel may push a custom
         * confirmation or registration screen. Empty when triggered from a command.
         */
        Optional<ScreenNavigator> navigator();

        /**
         * Persists this channel as enabled for {@link #player()} after an
         * asynchronous or external registration flow finishes.
         *
         * @return {@code true} if activation was persisted, or {@code false} if
         *         this request was already invalidated (for example, by a
         *         subsequent disable) and therefore ignored
         */
        CompletableFuture<Boolean> completeActivation();
    }

    /**
     * Outcome of a {@link #requestEnable(ActivationContext)} invocation.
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
