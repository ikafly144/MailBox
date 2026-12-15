package net.sabafly.mailBox.notification;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.configuration.Messages;
import net.sabafly.mailBox.database.Database;
import net.sabafly.mailBox.ui.core.ScreenNavigator;
import net.sabafly.mailBox.service.AsyncExecutor;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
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

    private final Supplier<Config> configSupplier;
    private final Supplier<Messages> messagesSupplier;
    private final Supplier<List<NotificationChannel>> channelsSupplier;
    private final PreferenceStore preferenceStore;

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
        if (!cfg.notification.channel(channel.id()).enabled) {
            return false;
        }
        Boolean userPref = lookupPreference(playerPreferences, channel.id());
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
                if (!channel.isAvailable()) {
                    continue;
                }
                boolean serverAllowed = cfg.notification.channel(channel.id()).enabled;
                if (!serverAllowed) {
                    continue;
                }
                boolean enabled = isEffectivelyEnabled(channel, cfg, prefs);
                result.add(new ChannelStatus(channel, enabled, true));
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
        if (opt.isEmpty() || !opt.get().isAvailable()) {
            return CompletableFuture.completedFuture(
                    NotificationChannel.ActivationResult.denied(
                            Component.text("Notification channel not found or unavailable: " + channelId, NamedTextColor.RED)));
        }
        NotificationChannel channel = opt.get();
        if (!cfg.notification.channel(channel.id()).enabled) {
            return CompletableFuture.completedFuture(
                    NotificationChannel.ActivationResult.denied(
                            Component.text("Notification channel is disabled by server configuration: " + channel.id(), NamedTextColor.RED)));
        }

        UUID playerId = player.getUniqueId();
        String canonicalId = channel.id().toLowerCase(Locale.ROOT);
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
            public CompletableFuture<Void> completeActivation() {
                return preferenceStore.setPreference(playerId, canonicalId, true);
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
            if (result.status() == NotificationChannel.ActivationResult.Status.ACTIVATED) {
                return preferenceStore.setPreference(playerId, canonicalId, true).thenApply(_ -> result);
            }
            return CompletableFuture.completedFuture(result);
        });
    }

    /**
     * Disables {@code channelId} for {@code player}, persists the preference,
     * and notifies the channel's {@link NotificationChannel#onDisableForPlayer}.
     */
    public CompletableFuture<Boolean> disableChannel(Player player, String channelId) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(channelId, "channelId");
        Optional<NotificationChannel> opt = findChannel(channelId);
        if (opt.isEmpty()) {
            return CompletableFuture.completedFuture(false);
        }
        NotificationChannel channel = opt.get();
        String canonicalId = channel.id().toLowerCase(Locale.ROOT);
        return preferenceStore.setPreference(player.getUniqueId(), canonicalId, false)
                .thenApply(_ -> {
                    try {
                        channel.onDisableForPlayer(player);
                    } catch (Throwable t) {
                        LOGGER.warn("Notification channel '{}' onDisableForPlayer failed for {}",
                                canonicalId, player.getUniqueId(), t);
                    }
                    return true;
                });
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
        preferenceStore.getPreferences(player.getUniqueId()).whenComplete((prefs, err) -> {
            Map<String, Boolean> resolvedPrefs = (err == null && prefs != null) ? prefs : Map.of();
            if (err != null) {
                LOGGER.warn("Failed to load notification preferences for {}, falling back to defaults",
                        player.getUniqueId(), err);
            }
            for (NotificationChannel channel : channels) {
                if (!isEffectivelyEnabled(channel, cfg, resolvedPrefs)) {
                    continue;
                }
                Config.ChannelConfig channelCfg = cfg.notification.channel(channel.id());
                List<MailNotification> filtered = notifications.stream()
                        .filter(n -> channelCfg.isKindEnabled(n.kind()))
                        .toList();
                if (filtered.isEmpty()) {
                    continue;
                }
                try {
                    if (filtered.size() == 1 && !filtered.getFirst().loginSummary()) {
                        channel.send(player, filtered.getFirst());
                    } else {
                        channel.sendBatch(player, filtered);
                    }
                } catch (Throwable t) {
                    LOGGER.warn("Notification channel '{}' failed to deliver to {}",
                            channel.id(), player.getUniqueId(), t);
                }
            }
        });
    }

    private Optional<NotificationChannel> findChannel(String channelId) {
        String normalized = channelId.trim().toLowerCase(Locale.ROOT);
        for (NotificationChannel channel : channelsSupplier.get()) {
            if (channel.id().equalsIgnoreCase(normalized)) {
                return Optional.of(channel);
            }
        }
        return Optional.empty();
    }

    private static @Nullable Boolean lookupPreference(Map<String, Boolean> prefs, String channelId) {
        Boolean exact = prefs.get(channelId);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, Boolean> entry : prefs.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(channelId)) {
                return entry.getValue();
            }
        }
        return null;
    }
}
