package net.sabafly.mailbox.common.service;

import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.PlayerMailStats;
import net.sabafly.mailbox.common.configuration.Config;
import org.jspecify.annotations.NullMarked;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Non-blocking per-player cache of mail statistics for placeholder/status queries.
 *
 * <p>Requests never block the caller thread on storage I/O: cache misses return
 * {@link PlayerMailStats#EMPTY} and trigger an asynchronous refresh, while stale
 * entries return the cached snapshot and schedule a single background update.
 */
@NullMarked
public class PlayerMailStatsCache {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlayerMailStatsCache.class);

    private record CacheEntry(PlayerMailStats stats, long fetchedAtMillis, boolean invalidated) {
    }

    private final DataStore dataStore;
    private final Supplier<Config> configSupplier;
    private final LongSupplier clockMillis;
    private final Predicate<UUID> isPlayerOnline;
    private final ConcurrentHashMap<UUID, CacheEntry> cache = new ConcurrentHashMap<>();
    private final Set<UUID> inFlight = ConcurrentHashMap.newKeySet();
    private final Set<UUID> pendingRefresh = ConcurrentHashMap.newKeySet();

    public PlayerMailStatsCache(
            DataStore dataStore,
            Supplier<Config> configSupplier) {
        this(dataStore, configSupplier, System::currentTimeMillis, _ -> false);
    }

    public PlayerMailStatsCache(
            DataStore dataStore,
            Supplier<Config> configSupplier,
            Predicate<UUID> isPlayerOnline) {
        this(dataStore, configSupplier, System::currentTimeMillis, isPlayerOnline);
    }

    public PlayerMailStatsCache(
            DataStore dataStore,
            Supplier<Config> configSupplier,
            LongSupplier clockMillis,
            Predicate<UUID> isPlayerOnline) {
        this.dataStore = Objects.requireNonNull(dataStore, "dataStore");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.clockMillis = Objects.requireNonNull(clockMillis, "clockMillis");
        this.isPlayerOnline = Objects.requireNonNull(isPlayerOnline, "isPlayerOnline");
    }

    public PlayerMailStats getOrTriggerRefresh(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        CacheEntry entry = cache.get(userId);
        if (entry == null) {
            refreshAsync(userId, false);
            return PlayerMailStats.EMPTY;
        }
        long ttlSeconds = configSupplier.get().placeholder != null
                ? Math.max(1, configSupplier.get().placeholder.cacheTtlSeconds)
                : 10L;
        long ttlMs = ttlSeconds * 1000L;
        if (entry.invalidated() || clockMillis.getAsLong() - entry.fetchedAtMillis() >= ttlMs) {
            refreshAsync(userId, false);
        }
        return entry.stats();
    }

    public CompletableFuture<PlayerMailStats> warmUp(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        return dataStore.mails().getPlayerMailStats(userId)
                .thenApply(stats -> {
                    cache.put(userId, new CacheEntry(stats, clockMillis.getAsLong(), false));
                    return stats;
                })
                .exceptionally(err -> {
                    LOGGER.warn("Failed to warm up mail stats cache for {}", userId, err);
                    CacheEntry existing = cache.get(userId);
                    return existing != null ? existing.stats() : PlayerMailStats.EMPTY;
                });
    }

    public void invalidateAndRefresh(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        cache.computeIfPresent(userId, (_, old) -> new CacheEntry(old.stats(), old.fetchedAtMillis(), true));
        if (cache.containsKey(userId) || isPlayerOnline.test(userId)) {
            refreshAsync(userId, true);
        }
    }

    public void evict(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        cache.remove(userId);
        pendingRefresh.remove(userId);
    }

    public void clear() {
        cache.clear();
        pendingRefresh.clear();
    }

    private void refreshAsync(UUID userId, boolean forceFollowUpIfInFlight) {
        if (!inFlight.add(userId)) {
            if (forceFollowUpIfInFlight) {
                pendingRefresh.add(userId);
            }
            return;
        }
        dataStore.mails().getPlayerMailStats(userId).whenComplete((stats, err) -> {
            try {
                if (err != null) {
                    LOGGER.warn("Failed to refresh mail stats cache for {}", userId, err);
                } else if (stats != null) {
                    cache.put(userId, new CacheEntry(stats, clockMillis.getAsLong(), false));
                }
            } finally {
                inFlight.remove(userId);
                if (pendingRefresh.remove(userId)) {
                    refreshAsync(userId, false);
                }
            }
        });
    }
}
