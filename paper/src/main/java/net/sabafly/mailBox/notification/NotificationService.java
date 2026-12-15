package net.sabafly.mailBox.notification;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.configuration.Messages;
import net.sabafly.mailBox.database.Database;
import net.sabafly.mailBox.service.AsyncExecutor;
import net.sabafly.mailBox.ui.core.ScreenNavigator;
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

        static PreferenceStore database(Database database, AsyncExecutor executor) {
            Objects.requireNonNull(database, "database");
            Objects.requireNonNull(executor, "executor");
            return new PreferenceStore() {
                @Override
                public CompletableFuture<Map<String, Boolean>> getPreferences(UUID playerId) {
                    return executor.supplyAsync(() -> database.getUserNotificationPreferences(playerId));
                }

                @Override
                public CompletableFuture<Void> setPreference(UUID playerId, String channelId, boolean enabled) {
                    return executor.runAsync(() -> database.setUserNotificationPreference(playerId, channelId, enabled));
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
            NotificationChannel.@Nullable ActivationResult activationResult) {

        public static ToggleResult notFound() {
            return new ToggleResult(false, false, null);
        }

        public static ToggleResult disabledResult() {
            return new ToggleResult(true, true, null);
        }

        public static ToggleResult enableAttempt(NotificationChannel.ActivationResult result) {
            return new ToggleResult(true, false, Objects.requireNonNull(result, "result"));
        }
    }

    private record PlayerChannelKey(UUID playerId, String channelId) {
    }

    /**
     * Per-(player, channel) generation & serialized mutation queue ensuring that
     * disabling a channel invalidates any in-flight or pending activation
     * requests, completes disable hooks before subsequent activations, and
     * serializes toggle read-modify-write operations.
     */
    private static final class ChannelMutationState {
        private long generation = 0L;
        private CompletableFuture<Void> tail = CompletableFuture.completedFuture(null);

        synchronized long currentGeneration() {
            return generation;
        }

        synchronized long bumpGeneration() {
            return ++generation;
        }

        synchronized CompletableFuture<Void> enqueueDisable(
                Supplier<CompletableFuture<Void>> writeAction,
                Runnable onAfterWriteSuccess) {
            generation++;
            CompletableFuture<Void> next = tail
                    .handle((_, _) -> (Void) null)
                    .thenCompose(_ -> writeAction.get())
                    .thenRun(onAfterWriteSuccess);
            tail = next.handle((_, _) -> (Void) null);
            return next;
        }

        synchronized CompletableFuture<Boolean> enqueueActivateIfValid(
                long expectedGeneration,
                Supplier<CompletableFuture<Void>> writeAction) {
            CompletableFuture<Boolean> next = tail
                    .handle((_, _) -> (Void) null)
                    .thenCompose(_ -> {
                        synchronized (ChannelMutationState.this) {
                            if (generation != expectedGeneration) {
                                return CompletableFuture.completedFuture(false);
                            }
                        }
                        return writeAction.get().thenApply(_ -> true);
                    });
            tail = next.handle((_, _) -> (Void) null);
            return next;
        }

        synchronized <T> CompletableFuture<T> enqueueSerialized(Supplier<CompletableFuture<T>> task) {
            CompletableFuture<T> next = tail
                    .handle((_, _) -> (Void) null)
                    .thenCompose(_ -> task.get());
            tail = next.handle((_, _) -> (Void) null);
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
    public CompletableFuture<List<ChannelStatus>> listChannelStatuses(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        Config cfg = configSupplier.get();
        List<NotificationChannel> channels = channelsSupplier.get();
        return preferenceStore.getPreferences(playerId).thenApply(prefs -> {
            List<ChannelStatus> result = new ArrayList<>();
            for (NotificationChannel channel : channels) {
                try {
                    if (!channel.isAvailable()) {
                        continue;
                    }
                    String canonicalId = canonicalChannelId(channel.id());
                    boolean serverAllowed = cfg.notification.channel(canonicalId).enabled;
                    if (!serverAllowed) {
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
     * Requests enabling {@code channelId} for {@code player}, invoking the
     * channel's {@link NotificationChannel#requestEnable} registration flow if
     * defined.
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
        boolean available;
        try {
            available = channel.isAvailable();
        } catch (Throwable t) {
            LOGGER.warn("Notification channel '{}' isAvailable() failed for {}", channel.id(), player.getUniqueId(), t);
            available = false;
        }
        if (!available) {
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

        UUID playerId = player.getUniqueId();
        ChannelMutationState state = mutationState(playerId, canonicalId);
        long requestGeneration = state.currentGeneration();
        return runEnableFlow(player, playerId, channel, canonicalId, navigator, state, requestGeneration, false);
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
                        () -> preferenceStore.setPreference(playerId, canonicalId, false),
                        () -> invokeDisableHookSafely(channel, canonicalId, player))
                .thenApply(_ -> true);
    }

    /**
     * Atomically reads the current effective state of {@code channelId} for
     * {@code player} and toggles it within the per-(player, channel) serialized
     * mutation queue so rapid consecutive toggles alternate predictably.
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
        boolean available;
        try {
            available = channel.isAvailable();
        } catch (Throwable t) {
            LOGGER.warn("Notification channel '{}' isAvailable() failed for {}", channel.id(), player.getUniqueId(), t);
            available = false;
        }
        String canonicalId = canonicalChannelId(channel.id());
        if (!available || !cfg.notification.channel(canonicalId).enabled) {
            return CompletableFuture.completedFuture(ToggleResult.notFound());
        }

        UUID playerId = player.getUniqueId();
        ChannelMutationState state = mutationState(playerId, canonicalId);
        return state.enqueueSerialized(() -> preferenceStore.getPreferences(playerId).thenCompose(prefs -> {
            Config latestCfg = configSupplier.get();
            if (!channel.isAvailable() || !latestCfg.notification.channel(canonicalId).enabled) {
                return CompletableFuture.completedFuture(ToggleResult.notFound());
            }
            boolean currentlyEnabled = isEffectivelyEnabled(channel, latestCfg, prefs);
            if (currentlyEnabled) {
                state.bumpGeneration();
                return preferenceStore.setPreference(playerId, canonicalId, false)
                        .thenRun(() -> invokeDisableHookSafely(channel, canonicalId, player))
                        .thenApply(_ -> ToggleResult.disabledResult());
            }
            long requestGeneration = state.currentGeneration();
            return runEnableFlow(player, playerId, channel, canonicalId, navigator, state, requestGeneration, true)
                    .thenApply(ToggleResult::enableAttempt);
        }));
    }

    private CompletableFuture<NotificationChannel.ActivationResult> runEnableFlow(
            Player player,
            UUID playerId,
            NotificationChannel channel,
            String canonicalId,
            @Nullable ScreenNavigator navigator,
            ChannelMutationState state,
            long requestGeneration,
            boolean alreadySerialized) {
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
                return state.enqueueActivateIfValid(
                        requestGeneration,
                        () -> preferenceStore.setPreference(playerId, canonicalId, true));
            }
        };

        CompletableFuture<NotificationChannel.ActivationResult> flow;
        try {
            flow = channel.requestEnable(context);
        } catch (Throwable t) {
            LOGGER.warn("Notification channel '{}' requestEnable failed for {}", canonicalId, playerId, t);
            return CompletableFuture.completedFuture(
                    NotificationChannel.ActivationResult.denied(
                            Component.text("Failed to enable notification channel: " + t.getMessage(), NamedTextColor.RED)));
        }
        if (flow == null) {
            return CompletableFuture.completedFuture(NotificationChannel.ActivationResult.denied(null));
        }
        return flow.thenCompose(result -> {
            if (result == null) {
                return CompletableFuture.completedFuture(NotificationChannel.ActivationResult.denied(null));
            }
            if (result.status() == NotificationChannel.ActivationResult.Status.ACTIVATED) {
                if (alreadySerialized) {
                    if (state.currentGeneration() != requestGeneration) {
                        return CompletableFuture.completedFuture(NotificationChannel.ActivationResult.denied(null));
                    }
                    return preferenceStore.setPreference(playerId, canonicalId, true)
                            .thenApply(_ -> result);
                }
                return state.enqueueActivateIfValid(
                                requestGeneration,
                                () -> preferenceStore.setPreference(playerId, canonicalId, true))
                        .thenApply(applied -> Boolean.TRUE.equals(applied)
                                ? result
                                : NotificationChannel.ActivationResult.denied(null));
            }
            if (result.status() == NotificationChannel.ActivationResult.Status.PENDING
                    && state.currentGeneration() != requestGeneration) {
                return CompletableFuture.completedFuture(NotificationChannel.ActivationResult.denied(null));
            }
            return CompletableFuture.completedFuture(result);
        });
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

    public void notifyLogin(Player player, Database.LoginNotificationSummary summary, int unreadNotifications) {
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
        Config cfg = configSupplier.get();
        List<NotificationChannel> channels = channelsSupplier.get();
        if (channels.isEmpty()) {
            return;
        }
        UUID playerId = player.getUniqueId();
        Map<String, Long> snapshotGenerations = new HashMap<>(channels.size());
        for (NotificationChannel channel : channels) {
            try {
                String canonicalId = canonicalChannelId(channel.id());
                snapshotGenerations.put(canonicalId, mutationState(playerId, canonicalId).currentGeneration());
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
            for (NotificationChannel channel : channels) {
                try {
                    String canonicalId = canonicalChannelId(channel.id());
                    Long expectedGeneration = snapshotGenerations.get(canonicalId);
                    if (expectedGeneration == null
                            || mutationState(playerId, canonicalId).currentGeneration() != expectedGeneration) {
                        continue;
                    }
                    if (!isEffectivelyEnabled(channel, cfg, prefs)) {
                        continue;
                    }
                    Config.ChannelConfig channelCfg = cfg.notification.channel(canonicalId);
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
