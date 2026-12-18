package net.sabafly.mailbox.paper.notification;

import net.sabafly.mailbox.api.extension.NotificationKind;

import net.sabafly.mailbox.api.extension.MailNotification;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.api.storage.LoginNotificationSummary;
import net.sabafly.mailbox.api.storage.NotificationStore;
import net.sabafly.mailbox.paper.ui.core.ScreenNavigator;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Coordinates mail notifications across registered {@link NotificationChannel}s
 * using server-level channel toggles, per-player preferences, and channel
 * defaults. Each enabled channel executes independently with no fallback.
 */
@NullMarked
public class NotificationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(NotificationService.class);

    /**
     * Persistence abstraction for per-player notification channel preferences.
     */
    public interface PreferenceStore {
        PreferenceStore EMPTY = new PreferenceStore() {
            @Override
            public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                return CompletableFuture.completedFuture(Map.of());
            }

            @Override
            public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                return CompletableFuture.completedFuture(null);
            }
        };

        CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId);

        CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled);

        static PreferenceStore dataStore(NotificationStore notificationStore) {
            Objects.requireNonNull(notificationStore, "notificationStore");
            return new PreferenceStore() {
                @Override
                public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                    return notificationStore.getUserNotificationPreferences(playerId);
                }

                @Override
                public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                    return notificationStore.setUserNotificationPreference(playerId, channelId, enabled);
                }
            };
        }
    }

    /**
     * Snapshot of a channel's effective state for a specific player.
     */
    public record ChannelStatus(
            NotificationChannel channel,
            boolean enabled,
            boolean serverAllowed) {
    }

    /**
     * Outcome of a serialized {@link #toggleChannel(Player, String, ScreenNavigator)}
     * operation.
     */
    public record ToggleResult(
            boolean found,
            boolean disabled,
            boolean superseded,
            NotificationChannel.@Nullable ActivationResult activationResult) {

        public static ToggleResult notFound() {
            return new ToggleResult(false, false, false, null);
        }

        public static ToggleResult disabledResult() {
            return new ToggleResult(true, true, false, null);
        }

        public static ToggleResult supersededResult() {
            return new ToggleResult(true, false, true, null);
        }

        public static ToggleResult enableAttempt(NotificationChannel.ActivationResult result) {
            return new ToggleResult(true, false, false, Objects.requireNonNull(result, "result"));
        }
    }

    private record PlayerChannelKey(UUID playerId, String channelId) {
    }

    private record DispatchSnapshot(long generation, long disableCompletionSeq, boolean disableInFlight) {
    }

    /**
     * Shares activation persistence state between
     * {@link NotificationChannel.ActivationContext#completeActivation()} and
     * {@link #finalizeActivationFlow} for a single enable request so an external
     * flow that calls {@code completeActivation()} and then returns
     * {@code ACTIVATED} does not issue a redundant second write.
     */
    private static final class ActivationSaveTracker {
        private final AtomicReference<@Nullable CompletableFuture<Boolean>> saveFuture = new AtomicReference<>();

        @Nullable CompletableFuture<Boolean> existingSave() {
            return saveFuture.get();
        }

        CompletableFuture<Boolean> saveOnce(Supplier<CompletableFuture<Boolean>> saver) {
            CompletableFuture<Boolean> existing = saveFuture.get();
            if (existing != null) {
                return existing;
            }
            CompletableFuture<Boolean> slot = new CompletableFuture<>();
            if (!saveFuture.compareAndSet(null, slot)) {
                CompletableFuture<Boolean> winner = saveFuture.get();
                return winner != null ? winner : slot;
            }
            try {
                saver.get().whenComplete((applied, err) -> {
                    if (err != null) {
                        slot.completeExceptionally(err);
                    } else {
                        slot.complete(applied);
                    }
                });
            } catch (Throwable t) {
                slot.completeExceptionally(t);
            }
            return slot;
        }
    }

    private sealed interface ToggleQueueOutcome {
        record Completed(ToggleResult result) implements ToggleQueueOutcome {
        }

        record ExternalFlowPending(
                NotificationChannel targetChannel,
                CompletableFuture<NotificationChannel.ActivationResult> flow,
                long requestGeneration,
                ActivationSaveTracker saveTracker) implements ToggleQueueOutcome {
        }
    }

    /**
     * Per-(player, channel) generation & serialized mutation queue ensuring that
     * disabling a channel invalidates any in-flight or pending activation
     * requests, completes disable hooks before subsequent activations, prevents
     * stale preference reads during an in-flight disable from delivering, and
     * serializes toggle read-modify-write operations without blocking the queue
     * on external registration futures.
     */
    private static final class ChannelMutationState {
        private long generation = 0L;
        private long explicitDisableSeq = 0L;
        private long disableCompletionSeq = 0L;
        private int activeDisables = 0;
        private CompletableFuture<Void> tail = CompletableFuture.completedFuture(null);

        synchronized long currentGeneration() {
            return generation;
        }

        synchronized long currentExplicitDisableSeq() {
            return explicitDisableSeq;
        }

        synchronized CompletableFuture<Void> currentTail() {
            return tail;
        }

        synchronized DispatchSnapshot dispatchSnapshot() {
            return new DispatchSnapshot(generation, disableCompletionSeq, activeDisables > 0);
        }

        synchronized boolean isDispatchStillValid(DispatchSnapshot snapshot) {
            return !snapshot.disableInFlight()
                    && activeDisables == 0
                    && generation == snapshot.generation()
                    && disableCompletionSeq == snapshot.disableCompletionSeq();
        }

        synchronized void beginInQueueDisable() {
            generation++;
            activeDisables++;
        }

        synchronized void endInQueueDisable() {
            activeDisables = Math.max(0, activeDisables - 1);
            disableCompletionSeq++;
        }

        synchronized CompletableFuture<Void> enqueueDisable(
                boolean explicitDisable,
                Supplier<CompletableFuture<Void>> writeAction,
                Runnable onAfterWriteSuccess) {
            generation++;
            if (explicitDisable) {
                explicitDisableSeq++;
            }
            activeDisables++;
            CompletableFuture<Void> prevTail = tail;
            CompletableFuture<Void> slot = new CompletableFuture<>();
            tail = slot;
            CompletableFuture<Void> next = prevTail
                    .handle((_, _) -> (Void) null)
                    .thenCompose(_ -> writeAction.get())
                    .thenRun(onAfterWriteSuccess)
                    .whenComplete((_, _) -> {
                        endInQueueDisable();
                        slot.complete(null);
                    });
            return next;
        }

        synchronized CompletableFuture<Boolean> enqueueActivateIfValid(
                long expectedGeneration,
                BooleanSupplier permissionGuard,
                Supplier<CompletableFuture<Void>> writeAction) {
            CompletableFuture<Void> prevTail = tail;
            CompletableFuture<Void> slot = new CompletableFuture<>();
            tail = slot;
            CompletableFuture<Boolean> next = prevTail
                    .handle((_, _) -> (Void) null)
                    .thenCompose(_ -> {
                        synchronized (ChannelMutationState.this) {
                            if (generation != expectedGeneration) {
                                return CompletableFuture.completedFuture(false);
                            }
                        }
                        if (!permissionGuard.getAsBoolean()) {
                            return CompletableFuture.completedFuture(false);
                        }
                        return writeAction.get().thenApply(_ -> true);
                    });
            next.whenComplete((_, _) -> slot.complete(null));
            return next;
        }

        synchronized <T> CompletableFuture<T> enqueueSerialized(Supplier<CompletableFuture<T>> task) {
            CompletableFuture<Void> prevTail = tail;
            CompletableFuture<Void> slot = new CompletableFuture<>();
            tail = slot;
            CompletableFuture<T> next = prevTail
                    .handle((_, _) -> (Void) null)
                    .thenCompose(_ -> task.get());
            next.whenComplete((_, _) -> slot.complete(null));
            return next;
        }
    }

    private final Supplier<Config> configSupplier;
    private final Supplier<Messages> messagesSupplier;
    private final Supplier<List<NotificationChannel>> channelsSupplier;
    private final PreferenceStore preferenceStore;
    private final ConcurrentHashMap<PlayerChannelKey, ChannelMutationState> mutationStates =
            new ConcurrentHashMap<>();

    public NotificationService(
            Supplier<Config> configSupplier,
            Supplier<Messages> messagesSupplier,
            Supplier<List<NotificationChannel>> channelsSupplier,
            PreferenceStore preferenceStore) {
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.messagesSupplier = Objects.requireNonNull(messagesSupplier, "messagesSupplier");
        this.channelsSupplier = Objects.requireNonNull(channelsSupplier, "channelsSupplier");
        this.preferenceStore = Objects.requireNonNull(preferenceStore, "preferenceStore");
    }

    /**
     * Resolves whether {@code channel} is effectively enabled for a player given
     * the server config and the player's stored preferences.
     * <p>
     * Precedence: server config ({@code false} forces disabled) &gt; player
     * preference &gt; {@link NotificationChannel#defaultEnabled()}.
     */
    public boolean isEffectivelyEnabled(
            NotificationChannel channel,
            Config cfg,
            Map<String, Boolean> playerPreferences) {
        if (!channel.isAvailable()) {
            return false;
        }
        String canonicalId = canonicalChannelId(channel.id());
        if (!cfg.notification.channel(canonicalId).enabled) {
            return false;
        }
        Boolean userPref = lookupPreference(playerPreferences, canonicalId);
        if (userPref != null) {
            return userPref;
        }
        return channel.defaultEnabled();
    }

    /**
     * Returns the current status of all available channels that are permitted by
     * server configuration for {@code playerId}.
     */
    public CompletableFuture<List<ChannelStatus>> listChannelStatuses(Player player) {
        Objects.requireNonNull(player, "player");
        UUID playerId = player.getUniqueId();
        List<NotificationChannel> channels = channelsSupplier.get();
        Map<String, Boolean> permissionSnapshot = snapshotPermissions(player, channels);
        return preferenceStore.getPreferences(playerId).thenApply(prefs -> {
            Config cfg = configSupplier.get();
            List<ChannelStatus> result = new ArrayList<>();
            for (NotificationChannel channel : channels) {
                try {
                    if (!channel.isAvailable()) {
                        continue;
                    }
                    String canonicalId = canonicalChannelId(channel.id());
                    boolean serverAllowed = cfg.notification.channel(canonicalId).enabled;
                    if (!serverAllowed || !Boolean.TRUE.equals(permissionSnapshot.get(canonicalId))) {
                        continue;
                    }
                    boolean enabled = isEffectivelyEnabled(channel, cfg, prefs);
                    result.add(new ChannelStatus(channel, enabled, true));
                } catch (Throwable t) {
                    LOGGER.warn("Notification channel '{}' failed while listing statuses for {}",
                            channel.id(), playerId, t);
                }
            }
            return Collections.unmodifiableList(result);
        });
    }

    /**
     * Requests enabling {@code channelId} for {@code player}, waiting for any
     * preceding disable write and {@link NotificationChannel#onDisableForPlayer}
     * hook to finish before re-validating server config/availability and
     * invoking {@link NotificationChannel#requestEnable}, without holding the
     * mutation queue open while external setup runs.
     */
    public CompletableFuture<NotificationChannel.ActivationResult> requestEnableChannel(
            Player player,
            String channelId,
            @Nullable ScreenNavigator navigator) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(channelId, "channelId");
        Config cfg = configSupplier.get();
        Optional<NotificationChannel> opt = findChannel(channelId);
        if (opt.isEmpty()) {
            return CompletableFuture.completedFuture(
                    NotificationChannel.ActivationResult.denied(
                            Component.text("Notification channel not found or unavailable: " + channelId, NamedTextColor.RED)));
        }
        NotificationChannel channel = opt.get();
        if (!isChannelAvailableSafely(channel, player.getUniqueId())) {
            return CompletableFuture.completedFuture(
                    NotificationChannel.ActivationResult.denied(
                            Component.text("Notification channel not found or unavailable: " + channelId, NamedTextColor.RED)));
        }
        String canonicalId = canonicalChannelId(channel.id());
        if (!cfg.notification.channel(canonicalId).enabled) {
            return CompletableFuture.completedFuture(
                    NotificationChannel.ActivationResult.denied(
                            Component.text("Notification channel is disabled by server configuration: " + canonicalId, NamedTextColor.RED)));
        }
        if (!NotificationPermissions.hasPermission(player, canonicalId)) {
            return CompletableFuture.completedFuture(
                    NotificationChannel.ActivationResult.denied(
                            Component.text("Missing permission: " + NotificationPermissions.permissionNode(canonicalId), NamedTextColor.RED)));
        }

        UUID playerId = player.getUniqueId();
        ChannelMutationState state = mutationState(playerId, canonicalId);
        long requestGeneration;
        CompletableFuture<Void> barrier;
        synchronized (state) {
            requestGeneration = state.currentGeneration();
            barrier = state.currentTail();
        }

        return barrier.handle((_, _) -> (Void) null).thenCompose(_ -> {
            long effectiveGeneration;
            synchronized (state) {
                if (state.currentGeneration() != requestGeneration) {
                    return CompletableFuture.completedFuture(NotificationChannel.ActivationResult.denied(null));
                }
                effectiveGeneration = state.currentGeneration();
            }
            // Re-validate channel registration, availability, and server config after waiting on barrier
            Optional<NotificationChannel> latestOpt = findChannel(canonicalId);
            if (latestOpt.isEmpty() || !isChannelAvailableSafely(latestOpt.get(), playerId)) {
                return CompletableFuture.completedFuture(
                        NotificationChannel.ActivationResult.denied(
                                Component.text("Notification channel not found or unavailable: " + canonicalId, NamedTextColor.RED)));
            }
            NotificationChannel latestChannel = latestOpt.get();
            if (!configSupplier.get().notification.channel(canonicalId).enabled) {
                return CompletableFuture.completedFuture(
                        NotificationChannel.ActivationResult.denied(
                                Component.text("Notification channel is disabled by server configuration: " + canonicalId, NamedTextColor.RED)));
            }
            if (!NotificationPermissions.hasPermission(player, canonicalId)) {
                return CompletableFuture.completedFuture(
                        NotificationChannel.ActivationResult.denied(
                                Component.text("Missing permission: " + NotificationPermissions.permissionNode(canonicalId), NamedTextColor.RED)));
            }
            ActivationSaveTracker saveTracker = new ActivationSaveTracker();
            CompletableFuture<NotificationChannel.ActivationResult> flow = invokeRequestEnable(
                    player, playerId, latestChannel, canonicalId, navigator, state, effectiveGeneration, saveTracker);
            return finalizeActivationFlow(player, playerId, latestChannel, canonicalId, state, effectiveGeneration, saveTracker, flow, false);
        });
    }

    /**
     * Disables {@code channelId} for {@code player}, invalidates any pending
     * activation requests, persists the preference (even if the channel is
     * temporarily unavailable), and notifies the channel's
     * {@link NotificationChannel#onDisableForPlayer} inside the serialized
     * per-(player, channel) queue so it completes before any subsequent enable.
     */
    public CompletableFuture<Boolean> disableChannel(Player player, String channelId) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(channelId, "channelId");
        Optional<NotificationChannel> opt = findChannel(channelId);
        if (opt.isEmpty()) {
            return CompletableFuture.completedFuture(false);
        }
        NotificationChannel channel = opt.get();
        UUID playerId = player.getUniqueId();
        String canonicalId = canonicalChannelId(channel.id());
        ChannelMutationState state = mutationState(playerId, canonicalId);
        return state.enqueueDisable(
                        true,
                        () -> preferenceStore.setPreference(playerId, canonicalId, false),
                        () -> invokeDisableHookSafely(channel, canonicalId, player))
                .thenApply(_ -> true);
    }

    /**
     * Atomically reads the current effective state of {@code channelId} for
     * {@code player} and toggles it within the per-(player, channel) serialized
     * mutation queue so rapid consecutive toggles alternate predictably, while
     * releasing the queue immediately when an external {@code requestEnable}
     * future is pending so subsequent disables never deadlock.
     */
    public CompletableFuture<ToggleResult> toggleChannel(
            Player player,
            String channelId,
            @Nullable ScreenNavigator navigator) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(channelId, "channelId");
        Config cfg = configSupplier.get();
        Optional<NotificationChannel> opt = findChannel(channelId);
        if (opt.isEmpty()) {
            return CompletableFuture.completedFuture(ToggleResult.notFound());
        }
        NotificationChannel channel = opt.get();
        String canonicalId = canonicalChannelId(channel.id());
        if (!isChannelAvailableSafely(channel, player.getUniqueId())
                || !cfg.notification.channel(canonicalId).enabled) {
            return CompletableFuture.completedFuture(ToggleResult.notFound());
        }

        UUID playerId = player.getUniqueId();
        ChannelMutationState state = mutationState(playerId, canonicalId);
        long acceptedDisableSeq = state.currentExplicitDisableSeq();

        CompletableFuture<ToggleQueueOutcome> queued = state.enqueueSerialized(() -> {
            if (state.currentExplicitDisableSeq() != acceptedDisableSeq) {
                return CompletableFuture.completedFuture(
                        new ToggleQueueOutcome.Completed(ToggleResult.supersededResult()));
            }
            return preferenceStore.getPreferences(playerId).thenCompose(prefs -> {
                Config latestCfg = configSupplier.get();
                Optional<NotificationChannel> latestOpt = findChannel(canonicalId);
                if (latestOpt.isEmpty()
                        || !isChannelAvailableSafely(latestOpt.get(), playerId)
                        || !latestCfg.notification.channel(canonicalId).enabled) {
                    return CompletableFuture.completedFuture(
                            new ToggleQueueOutcome.Completed(ToggleResult.notFound()));
                }
                NotificationChannel latestChannel = latestOpt.get();
                boolean currentlyEnabled = isEffectivelyEnabled(latestChannel, latestCfg, prefs);
                if (currentlyEnabled) {
                    if (state.currentExplicitDisableSeq() != acceptedDisableSeq) {
                        return CompletableFuture.completedFuture(
                                new ToggleQueueOutcome.Completed(ToggleResult.supersededResult()));
                    }
                    state.beginInQueueDisable();
                    return CompletableFuture.completedFuture(null)
                            .thenCompose(_ -> preferenceStore.setPreference(playerId, canonicalId, false))
                            .thenRun(() -> invokeDisableHookSafely(latestChannel, canonicalId, player))
                            .whenComplete((_, _) -> state.endInQueueDisable())
                            .thenApply(_ -> (ToggleQueueOutcome) new ToggleQueueOutcome.Completed(
                                    ToggleResult.disabledResult()));
                }
                if (!NotificationPermissions.hasPermission(player, canonicalId)) {
                    return CompletableFuture.completedFuture(
                            new ToggleQueueOutcome.Completed(
                                    ToggleResult.enableAttempt(
                                            NotificationChannel.ActivationResult.denied(
                                                    Component.text("Missing permission: " + NotificationPermissions.permissionNode(canonicalId), NamedTextColor.RED)))));
                }
                long enableGeneration;
                synchronized (state) {
                    if (state.currentExplicitDisableSeq() != acceptedDisableSeq) {
                        return CompletableFuture.completedFuture(
                                new ToggleQueueOutcome.Completed(ToggleResult.supersededResult()));
                    }
                    enableGeneration = state.currentGeneration();
                }
                ActivationSaveTracker saveTracker = new ActivationSaveTracker();
                CompletableFuture<NotificationChannel.ActivationResult> flow = invokeRequestEnable(
                        player, playerId, latestChannel, canonicalId, navigator, state, enableGeneration, saveTracker);
                if (flow.isDone() && !flow.isCompletedExceptionally()) {
                    NotificationChannel.ActivationResult immediate = flow.getNow(null);
                    if (immediate == null || immediate.status() != NotificationChannel.ActivationResult.Status.ACTIVATED) {
                        return finalizeActivationFlow(
                                        player, playerId, latestChannel, canonicalId, state, enableGeneration, saveTracker, flow, true)
                                .thenApply(res -> new ToggleQueueOutcome.Completed(ToggleResult.enableAttempt(res)));
                    }
                    // Try claiming direct in-queue persistence atomically; if another thread already
                    // called completeActivation() and queued onto tail, release queue first.
                    boolean[] claimedDirect = {false};
                    CompletableFuture<Boolean> claimedFuture = saveTracker.saveOnce(() -> {
                        claimedDirect[0] = true;
                        if (state.currentGeneration() != enableGeneration
                                || !NotificationPermissions.hasPermission(player, canonicalId)
                                || !isChannelStillSelected(canonicalId, latestChannel)) {
                            return CompletableFuture.completedFuture(false);
                        }
                        return preferenceStore.setPreference(playerId, canonicalId, true)
                                .thenApply(_ -> true);
                    });
                    if (claimedDirect[0]) {
                        return claimedFuture.thenApply(applied -> {
                            NotificationChannel.ActivationResult finalRes =
                                    Boolean.TRUE.equals(applied) && state.currentGeneration() == enableGeneration
                                            ? immediate
                                            : NotificationChannel.ActivationResult.denied(null);
                            return (ToggleQueueOutcome) new ToggleQueueOutcome.Completed(
                                    ToggleResult.enableAttempt(finalRes));
                        });
                    }
                }
                return CompletableFuture.completedFuture(
                        new ToggleQueueOutcome.ExternalFlowPending(latestChannel, flow, enableGeneration, saveTracker));
            });
        });

        return queued.thenCompose(outcome -> switch (outcome) {
            case ToggleQueueOutcome.Completed completed -> CompletableFuture.completedFuture(completed.result());
            case ToggleQueueOutcome.ExternalFlowPending pending -> finalizeActivationFlow(
                    player, playerId, pending.targetChannel(), canonicalId, state, pending.requestGeneration(),
                    pending.saveTracker(), pending.flow(), false)
                    .thenApply(ToggleResult::enableAttempt);
        });
    }

    private CompletableFuture<NotificationChannel.ActivationResult> invokeRequestEnable(
            Player player,
            UUID playerId,
            NotificationChannel channel,
            String canonicalId,
            @Nullable ScreenNavigator navigator,
            ChannelMutationState state,
            long requestGeneration,
            ActivationSaveTracker saveTracker) {
        NotificationChannel.ActivationContext context = new NotificationChannel.ActivationContext() {
            @Override
            public Player player() {
                return player;
            }

            @Override
            public Optional<ScreenNavigator> navigator() {
                return Optional.ofNullable(navigator);
            }

            @Override
            public CompletableFuture<Boolean> completeActivation() {
                return saveTracker.saveOnce(() -> state.enqueueActivateIfValid(
                        requestGeneration,
                        () -> NotificationPermissions.hasPermission(player, canonicalId)
                                && isChannelStillSelected(canonicalId, channel),
                        () -> preferenceStore.setPreference(playerId, canonicalId, true)));
            }
        };

        try {
            CompletableFuture<NotificationChannel.ActivationResult> flow = channel.requestEnable(context);
            return flow != null
                    ? flow
                    : CompletableFuture.completedFuture(NotificationChannel.ActivationResult.denied(null));
        } catch (Throwable t) {
            LOGGER.warn("Notification channel '{}' requestEnable failed for {}", canonicalId, playerId, t);
            return CompletableFuture.completedFuture(
                    NotificationChannel.ActivationResult.denied(
                            Component.text("Failed to enable notification channel: " + t.getMessage(), NamedTextColor.RED)));
        }
    }

    private boolean isChannelStillSelected(String canonicalId, NotificationChannel expectedChannel) {
        return findChannel(canonicalId)
                .map(current -> current == expectedChannel)
                .orElse(false);
    }

    private CompletableFuture<NotificationChannel.ActivationResult> finalizeActivationFlow(
            Player player,
            UUID playerId,
            NotificationChannel targetChannel,
            String canonicalId,
            ChannelMutationState state,
            long requestGeneration,
            ActivationSaveTracker saveTracker,
            CompletableFuture<NotificationChannel.ActivationResult> flow,
            boolean alreadySerialized) {
        return flow.thenCompose(result -> {
            if (result == null) {
                return CompletableFuture.completedFuture(NotificationChannel.ActivationResult.denied(null));
            }
            if (result.status() == NotificationChannel.ActivationResult.Status.ACTIVATED) {
                CompletableFuture<Boolean> existingSave = saveTracker.existingSave();
                if (existingSave != null) {
                    return existingSave.thenApply(applied ->
                            Boolean.TRUE.equals(applied)
                                    && state.currentGeneration() == requestGeneration
                                    && isChannelStillSelected(canonicalId, targetChannel)
                                    ? result
                                    : NotificationChannel.ActivationResult.denied(null));
                }
                if (alreadySerialized) {
                    CompletableFuture<Boolean> save = saveTracker.saveOnce(() -> {
                        if (state.currentGeneration() != requestGeneration
                                || !NotificationPermissions.hasPermission(player, canonicalId)
                                || !isChannelStillSelected(canonicalId, targetChannel)) {
                            return CompletableFuture.completedFuture(false);
                        }
                        return preferenceStore.setPreference(playerId, canonicalId, true)
                                .thenApply(_ -> true);
                    });
                    return save.thenApply(applied -> Boolean.TRUE.equals(applied)
                            ? result
                            : NotificationChannel.ActivationResult.denied(null));
                }
                return saveTracker.saveOnce(() -> state.enqueueActivateIfValid(
                                requestGeneration,
                                () -> NotificationPermissions.hasPermission(player, canonicalId)
                                        && isChannelStillSelected(canonicalId, targetChannel),
                                () -> preferenceStore.setPreference(playerId, canonicalId, true)))
                        .thenApply(applied -> Boolean.TRUE.equals(applied)
                                ? result
                                : NotificationChannel.ActivationResult.denied(null));
            }
            if (result.status() == NotificationChannel.ActivationResult.Status.PENDING
                    && (state.currentGeneration() != requestGeneration
                            || !isChannelStillSelected(canonicalId, targetChannel))) {
                return CompletableFuture.completedFuture(NotificationChannel.ActivationResult.denied(null));
            }
            return CompletableFuture.completedFuture(result);
        });
    }

    private boolean isChannelAvailableSafely(NotificationChannel channel, UUID playerId) {
        try {
            return channel.isAvailable();
        } catch (Throwable t) {
            LOGGER.warn("Notification channel '{}' isAvailable() failed for {}", channel.id(), playerId, t);
            return false;
        }
    }

    private void invokeDisableHookSafely(NotificationChannel channel, String canonicalId, Player player) {
        try {
            channel.onDisableForPlayer(player);
        } catch (Throwable t) {
            LOGGER.warn("Notification channel '{}' onDisableForPlayer failed for {}",
                    canonicalId, player.getUniqueId(), t);
        }
    }

    public void notifyNewMail(Player player, int count) {
        if (count <= 0) {
            return;
        }
        dispatch(player, List.of(new MailNotification(NotificationKind.NEW_MAIL, count, false)));
    }

    public void notifyLogin(Player player, LoginNotificationSummary summary, int unreadNotifications) {
        List<MailNotification> notifications = new ArrayList<>(4);
        if (unreadNotifications > 0) {
            notifications.add(new MailNotification(NotificationKind.NEW_MAIL, unreadNotifications, true));
        }
        if (summary.unreadMails() > 0) {
            notifications.add(new MailNotification(NotificationKind.UNREAD_MAIL, summary.unreadMails(), true));
        }
        if (summary.unclaimedAttachments() > 0) {
            notifications.add(new MailNotification(
                    NotificationKind.UNRECEIVED_ATTACHMENT, summary.unclaimedAttachments(), true));
        }
        if (summary.pendingCodMails() > 0) {
            notifications.add(new MailNotification(NotificationKind.PENDING_COD_MAIL, summary.pendingCodMails(), true));
        }
        if (notifications.isEmpty()) {
            return;
        }
        dispatch(player, notifications);
    }

    private void dispatch(Player player, List<MailNotification> notifications) {
        List<NotificationChannel> channels = channelsSupplier.get();
        if (channels.isEmpty()) {
            return;
        }
        UUID playerId = player.getUniqueId();
        Map<String, DispatchSnapshot> snapshotGenerations = new HashMap<>(channels.size());
        Map<String, Boolean> permissionSnapshot = snapshotPermissions(player, channels);
        for (NotificationChannel channel : channels) {
            try {
                String canonicalId = canonicalChannelId(channel.id());
                ChannelMutationState state = mutationStates.get(new PlayerChannelKey(playerId, canonicalId));
                snapshotGenerations.put(
                        canonicalId,
                        state != null ? state.dispatchSnapshot() : new DispatchSnapshot(0L, 0L, false));
            } catch (Throwable t) {
                LOGGER.warn("Notification channel failed to provide id before dispatch for {}", playerId, t);
            }
        }
        preferenceStore.getPreferences(playerId).whenComplete((prefs, err) -> {
            if (err != null || prefs == null) {
                LOGGER.warn("Failed to load notification preferences for {}, skipping delivery to preserve opt-outs",
                        playerId, err);
                return;
            }
            Config latestCfg = configSupplier.get();
            for (NotificationChannel channel : channels) {
                try {
                    String canonicalId = canonicalChannelId(channel.id());
                    DispatchSnapshot snapshot = snapshotGenerations.get(canonicalId);
                    if (snapshot == null) {
                        continue;
                    }
                    ChannelMutationState currentState = mutationStates.get(new PlayerChannelKey(playerId, canonicalId));
                    boolean stillValid = currentState == null
                            ? (!snapshot.disableInFlight() && snapshot.generation() == 0L && snapshot.disableCompletionSeq() == 0L)
                            : currentState.isDispatchStillValid(snapshot);
                    if (!stillValid) {
                        continue;
                    }
                    if (!Boolean.TRUE.equals(permissionSnapshot.get(canonicalId))
                            || !isEffectivelyEnabled(channel, latestCfg, prefs)) {
                        continue;
                    }
                    Config.ChannelConfig channelCfg = latestCfg.notification.channel(canonicalId);
                    List<MailNotification> filtered = notifications.stream()
                            .filter(n -> channelCfg.isKindEnabled(n.kind()))
                            .toList();
                    if (filtered.isEmpty()) {
                        continue;
                    }
                    if (filtered.size() == 1 && !filtered.getFirst().loginSummary()) {
                        channel.send(player, filtered.getFirst());
                    } else {
                        channel.sendBatch(player, filtered);
                    }
                } catch (Throwable t) {
                    LOGGER.warn("Notification channel '{}' failed to deliver to {}",
                            channel.id(), playerId, t);
                }
            }
        });
    }

    private Map<String, Boolean> snapshotPermissions(Player player, List<NotificationChannel> channels) {
        Map<String, Boolean> snapshot = new HashMap<>(channels.size());
        for (NotificationChannel channel : channels) {
            try {
                String canonicalId = canonicalChannelId(channel.id());
                snapshot.put(canonicalId, NotificationPermissions.hasPermission(player, canonicalId));
            } catch (Throwable t) {
                LOGGER.warn("Notification channel failed while checking permissions for {}", player.getUniqueId(), t);
            }
        }
        return snapshot;
    }

    int trackedMutationStateCount() {
        return mutationStates.size();
    }

    private ChannelMutationState mutationState(UUID playerId, String canonicalChannelId) {
        return mutationStates.computeIfAbsent(
                new PlayerChannelKey(playerId, canonicalChannelId),
                _ -> new ChannelMutationState());
    }

    private Optional<NotificationChannel> findChannel(String channelId) {
        String normalized = canonicalChannelId(channelId);
        for (NotificationChannel channel : channelsSupplier.get()) {
            if (canonicalChannelId(channel.id()).equals(normalized)) {
                return Optional.of(channel);
            }
        }
        return Optional.empty();
    }

    static String canonicalChannelId(String channelId) {
        return channelId.trim().toLowerCase(Locale.ROOT);
    }

    private static @Nullable Boolean lookupPreference(Map<String, Boolean> prefs, String canonicalChannelId) {
        Boolean exact = prefs.get(canonicalChannelId);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, Boolean> entry : prefs.entrySet()) {
            if (entry.getKey() != null && canonicalChannelId(entry.getKey()).equals(canonicalChannelId)) {
                return entry.getValue();
            }
        }
        return null;
    }
}
