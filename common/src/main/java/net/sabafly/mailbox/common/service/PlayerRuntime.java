package net.sabafly.mailbox.common.service;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Platform bridge for online player state, permissions, synchronous player-thread
 * scheduling, and attachment requirement/delivery/refund operations.
 */
@NullMarked
public interface PlayerRuntime {

    boolean isOnline(UUID playerId);

    Collection<UUID> onlinePlayerIds();

    String playerName(UUID playerId);

    @Nullable
    String worldName(UUID playerId);

    TriState permissionValue(UUID playerId, String node);

    default boolean hasPermission(UUID playerId, String node) {
        return permissionValue(playerId, node) == TriState.TRUE;
    }

    /**
     * Schedules {@code task} on the thread owning the online player.
     *
     * @return {@code true} if scheduled, {@code false} if the player is offline/retired
     */
    boolean scheduleSync(UUID playerId, Runnable task, Runnable retired);

    default void runSync(UUID playerId, Runnable task) {
        scheduleSync(playerId, task, () -> {});
    }

    /**
     * Returns the Adventure {@link Audience} for an online player, if available.
     */
    default Optional<Audience> audience(UUID playerId) {
        return Optional.empty();
    }

    /**
     * Sends a message to an online player if they are currently connected.
     */
    default void sendMessage(UUID playerId, Component message) {
        audience(playerId).ifPresent(a -> a.sendMessage(message));
    }

    /**
     * Presents a titled notice to an online player (e.g., via a dialog UI on Paper,
     * or falling back to chat messages on headless/proxy platforms).
     *
     * @return {@code true} if the notice was accepted/displayed to an available player target,
     *         {@code false} if no display target was available
     */
    default boolean showNotice(UUID playerId, Component title, Component body) {
        Optional<Audience> target = audience(playerId);
        if (target.isEmpty()) {
            return false;
        }
        Audience a = target.get();
        a.sendMessage(title);
        a.sendMessage(body);
        return true;
    }

    /**
     * Dispatches a command as the server console on the appropriate platform thread.
     *
     * @return {@code true} if the command was accepted/scheduled, {@code false} if unsupported
     */
    default boolean dispatchConsoleCommand(String command) {
        return false;
    }

    /**
     * Dispatches a command as the specified online player on their owning platform thread.
     *
     * @return {@code true} if the command was accepted/scheduled, {@code false} if offline or unsupported
     */
    default boolean dispatchPlayerCommand(UUID playerId, String command) {
        return false;
    }

    boolean checkAttachmentRequirement(UUID playerId, CommonAttachment<?> attachment);

    boolean consumeAttachmentRequirement(UUID playerId, CommonAttachment<?> attachment);

    void applyAttachment(UUID playerId, CommonAttachment<?> attachment);

    /**
     * Refunds a non-currency attachment that was already consumed during a failed
     * send operation (e.g., returning an {@code ItemAttachment} to the player's inventory).
     */
    void refundConsumedAttachment(UUID playerId, CommonAttachment<?> attachment);

    /**
     * Minimal headless {@link PlayerRuntime} for non-interactive/test environments
     * where no players are online.
     */
    static PlayerRuntime headless() {
        return new PlayerRuntime() {
            @Override
            public boolean isOnline(UUID playerId) {
                return false;
            }

            @Override
            public Collection<UUID> onlinePlayerIds() {
                return List.of();
            }

            @Override
            public String playerName(UUID playerId) {
                return playerId.toString();
            }

            @Override
            public @Nullable String worldName(UUID playerId) {
                return null;
            }

            @Override
            public TriState permissionValue(UUID playerId, String node) {
                return TriState.NOT_SET;
            }

            @Override
            public boolean scheduleSync(UUID playerId, Runnable task, Runnable retired) {
                task.run();
                return true;
            }

            @Override
            public boolean checkAttachmentRequirement(UUID playerId, CommonAttachment<?> attachment) {
                return attachment.checkRequirement(playerId);
            }

            @Override
            public boolean consumeAttachmentRequirement(UUID playerId, CommonAttachment<?> attachment) {
                return attachment.consumeRequirement(playerId);
            }

            @Override
            public void applyAttachment(UUID playerId, CommonAttachment<?> attachment) {
                attachment.apply(playerId);
            }

            @Override
            public void refundConsumedAttachment(UUID playerId, CommonAttachment<?> attachment) {
                // No-op in headless runtime
            }
        };
    }
}
