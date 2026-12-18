package net.sabafly.mailbox.common.service;

import net.sabafly.mailbox.common.concurrent.AsyncExecutor;

import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.MailStore;
import net.sabafly.mailbox.api.storage.PlayerMailStats;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class PlayerMailStatsCacheTest {

    private AsyncExecutor executor;
    private DataStore dataStore;
    private MailStore mailStore;
    private Config config;
    private AtomicLong fakeClockMs;
    private UUID playerId;

    @BeforeEach
    void setUp() {
        executor = new AsyncExecutor("StatsCacheTest", 2);
        dataStore = Mockito.mock(DataStore.class);
        mailStore = Mockito.mock(MailStore.class);
        when(dataStore.mails()).thenReturn(mailStore);
        config = new Config();
        config.placeholder.cacheTtlSeconds = 10;
        fakeClockMs = new AtomicLong(1_000_000L);
        playerId = UUID.randomUUID();
    }

    @AfterEach
    void tearDown() {
        executor.shutdown();
    }

    @Test
    void cacheMissReturnsEmptyImmediatelyAndLoadsAsynchronously() throws Exception {
        var loadedStats = new PlayerMailStats(5, 2, 1L, 0, "Hello", "System");
        CountDownLatch dbCalled = new CountDownLatch(1);
        CountDownLatch allowReturn = new CountDownLatch(1);

        when(mailStore.getPlayerMailStats(playerId)).thenAnswer(_ -> executor.supplyAsync(() -> {
            dbCalled.countDown();
            try {
                assertTrue(allowReturn.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                fail(e);
            }
            return loadedStats;
        }));

        var cache = new PlayerMailStatsCache(dataStore, () -> config, fakeClockMs::get, _ -> true);

        // Must return immediately without blocking on DB
        assertEquals(PlayerMailStats.EMPTY, cache.getOrTriggerRefresh(playerId));
        assertTrue(dbCalled.await(5, TimeUnit.SECONDS));

        allowReturn.countDown();
        waitUntil(() -> loadedStats.equals(cache.getOrTriggerRefresh(playerId)));
        assertEquals(loadedStats, cache.getOrTriggerRefresh(playerId));
    }

    @Test
    void respectsTtlAndDeduplicatesConcurrentRefreshes() throws Exception {
        var initial = new PlayerMailStats(1, 1, 0L, 0, "First", "Alice");
        var refreshed = new PlayerMailStats(2, 2, 1L, 0, "Second", "Bob");
        AtomicInteger callCount = new AtomicInteger();
        CountDownLatch refreshStarted = new CountDownLatch(1);
        CountDownLatch allowRefreshFinish = new CountDownLatch(1);

        when(mailStore.getPlayerMailStats(playerId)).thenAnswer(_ -> {
            int n = callCount.incrementAndGet();
            if (n == 1) {
                return CompletableFuture.completedFuture(initial);
            }
            return executor.supplyAsync(() -> {
                refreshStarted.countDown();
                try {
                    assertTrue(allowRefreshFinish.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    fail(e);
                }
                return refreshed;
            });
        });

        var cache = new PlayerMailStatsCache(dataStore, () -> config, fakeClockMs::get, _ -> true);
        assertEquals(initial, cache.warmUp(playerId).get(5, TimeUnit.SECONDS));
        assertEquals(1, callCount.get());

        // Within TTL (9s < 10s): no DB query
        fakeClockMs.addAndGet(9_000L);
        for (int i = 0; i < 5; i++) {
            assertEquals(initial, cache.getOrTriggerRefresh(playerId));
        }
        assertEquals(1, callCount.get());

        // Past TTL (10s): returns stale value immediately and triggers exactly 1 async refresh
        fakeClockMs.addAndGet(1_000L);
        assertEquals(initial, cache.getOrTriggerRefresh(playerId));
        assertTrue(refreshStarted.await(5, TimeUnit.SECONDS));
        assertEquals(initial, cache.getOrTriggerRefresh(playerId));
        assertEquals(initial, cache.getOrTriggerRefresh(playerId));

        allowRefreshFinish.countDown();
        waitUntil(() -> refreshed.equals(cache.getOrTriggerRefresh(playerId)));
        assertEquals(2, callCount.get());
    }

    @Test
    void invalidateAndRefreshUpdatesCachedValueAndEvictClearsIt() throws Exception {
        var v1 = new PlayerMailStats(1, 1, 0L, 0, "One", "Alice");
        var v2 = new PlayerMailStats(2, 0, 0L, 0, "Two", "Bob");
        AtomicInteger calls = new AtomicInteger();

        when(mailStore.getPlayerMailStats(playerId)).thenAnswer(
                _ -> executor.supplyAsync(() -> calls.incrementAndGet() == 1 ? v1 : v2));

        var cache = new PlayerMailStatsCache(dataStore, () -> config, fakeClockMs::get, _ -> true);
        assertEquals(v1, cache.warmUp(playerId).get(5, TimeUnit.SECONDS));

        cache.invalidateAndRefresh(playerId);
        waitUntil(() -> v2.equals(cache.getOrTriggerRefresh(playerId)));
        assertEquals(v2, cache.getOrTriggerRefresh(playerId));

        cache.evict(playerId);
        // After eviction, returns EMPTY while scheduling fresh load
        when(mailStore.getPlayerMailStats(playerId)).thenAnswer(_ -> executor.supplyAsync(() -> v1));
        assertEquals(PlayerMailStats.EMPTY, cache.getOrTriggerRefresh(playerId));
        waitUntil(() -> v1.equals(cache.getOrTriggerRefresh(playerId)));
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000L;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                fail("Condition did not become true within timeout");
            }
            Thread.sleep(10L);
        }
    }
}
