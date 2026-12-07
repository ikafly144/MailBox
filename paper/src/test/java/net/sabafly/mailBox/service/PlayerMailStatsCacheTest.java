package net.sabafly.mailBox.service;

import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.database.Database;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

class PlayerMailStatsCacheTest {

    private AsyncExecutor executor;
    private Database database;
    private Config config;
    private AtomicLong fakeClockMs;
    private UUID playerId;

    @BeforeEach
    void setUp() {
        executor = new AsyncExecutor("StatsCacheTest", 2);
        database = Mockito.mock(Database.class);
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
        var loadedStats = new Database.PlayerMailStats(5, 2, 1L, 0, "Hello", "System");
        CountDownLatch dbCalled = new CountDownLatch(1);
        CountDownLatch allowReturn = new CountDownLatch(1);

        when(database.getPlayerMailStats(playerId)).thenAnswer(_ -> {
            dbCalled.countDown();
            assertTrue(allowReturn.await(5, TimeUnit.SECONDS));
            return loadedStats;
        });

        var cache = new PlayerMailStatsCache(database, executor, () -> config, fakeClockMs::get, _ -> true);

        // Must return immediately without blocking on DB
        assertEquals(Database.PlayerMailStats.EMPTY, cache.getOrTriggerRefresh(playerId));
        assertTrue(dbCalled.await(5, TimeUnit.SECONDS));

        allowReturn.countDown();
        waitUntil(() -> loadedStats.equals(cache.getOrTriggerRefresh(playerId)));
        assertEquals(loadedStats, cache.getOrTriggerRefresh(playerId));
    }

    @Test
    void respectsTtlAndDeduplicatesConcurrentRefreshes() throws Exception {
        var initial = new Database.PlayerMailStats(1, 1, 0L, 0, "First", "Alice");
        var refreshed = new Database.PlayerMailStats(2, 2, 1L, 0, "Second", "Bob");
        AtomicInteger callCount = new AtomicInteger();
        CountDownLatch refreshStarted = new CountDownLatch(1);
        CountDownLatch allowRefreshFinish = new CountDownLatch(1);

        when(database.getPlayerMailStats(playerId)).thenAnswer(_ -> {
            int n = callCount.incrementAndGet();
            if (n == 1) {
                return initial;
            }
            refreshStarted.countDown();
            assertTrue(allowRefreshFinish.await(5, TimeUnit.SECONDS));
            return refreshed;
        });

        var cache = new PlayerMailStatsCache(database, executor, () -> config, fakeClockMs::get, _ -> true);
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
        var v1 = new Database.PlayerMailStats(1, 1, 0L, 0, "One", "Alice");
        var v2 = new Database.PlayerMailStats(2, 0, 0L, 0, "Two", "Bob");
        AtomicInteger calls = new AtomicInteger();

        when(database.getPlayerMailStats(playerId)).thenAnswer(_ -> calls.incrementAndGet() == 1 ? v1 : v2);

        var cache = new PlayerMailStatsCache(database, executor, () -> config, fakeClockMs::get, _ -> true);
        assertEquals(v1, cache.warmUp(playerId).get(5, TimeUnit.SECONDS));

        cache.invalidateAndRefresh(playerId);
        waitUntil(() -> v2.equals(cache.getOrTriggerRefresh(playerId)));
        assertEquals(v2, cache.getOrTriggerRefresh(playerId));

        cache.evict(playerId);
        // After eviction, returns EMPTY while scheduling fresh load
        when(database.getPlayerMailStats(playerId)).thenReturn(v1);
        assertEquals(Database.PlayerMailStats.EMPTY, cache.getOrTriggerRefresh(playerId));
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
