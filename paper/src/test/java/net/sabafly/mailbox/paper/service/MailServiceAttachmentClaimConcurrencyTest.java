package net.sabafly.mailbox.paper.service;

import net.sabafly.mailbox.common.service.MailServiceImpl;

import net.sabafly.mailbox.paper.TestStorageMappers;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.common.concurrent.AsyncExecutor;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.mail.MailImpl;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.paper.mail.attachments.ItemAttachment;
import net.sabafly.mailbox.common.storage.h2.H2DataStore;
import net.sabafly.mailbox.common.storage.StorageMapper;
import net.sabafly.mailbox.api.event.AttachmentClaimEvent;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.BulkClaimResult;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

class MailServiceAttachmentClaimConcurrencyTest {

    private TestH2 database;
    private StorageMapper mapper;
    private AsyncExecutor executor;
    private ExecutorService playerSyncExecutor;
    private MailServiceImpl mailService;
    private PlayerMailUser receiverUser;
    private Player receiverPlayer;
    private ItemStack dummyIcon;

    private final Set<UUID> cancelledAttachmentIds = ConcurrentHashMap.newKeySet();
    private final AtomicInteger applyInvocations = new AtomicInteger();
    private final AtomicReference<RuntimeException> failOnNextApply = new AtomicReference<>();
    private final AtomicInteger failOnApplyIndex = new AtomicInteger(-1);
    private final AtomicReference<Runnable> beforePlayerSyncHook = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        dummyIcon = Mockito.mock(ItemStack.class);
        when(dummyIcon.clone()).thenReturn(dummyIcon);
        when(dummyIcon.serializeAsBytes()).thenReturn("ITEM".getBytes(StandardCharsets.UTF_8));
        ItemCodec stubCodec = new ItemCodec() {
            @Override
            public byte[] serialize(ItemStack item) {
                return "X".getBytes(StandardCharsets.UTF_8);
            }

            @Override
            public ItemStack deserialize(byte[] bytes) {
                return dummyIcon;
            }

            @Override
            public byte[] fallbackPreviewBytes() {
                return "F".getBytes(StandardCharsets.UTF_8);
            }
        };

        mapper = TestStorageMappers.mapper(stubCodec);
        database = new TestH2(
                "jdbc:h2:mem:claim_concurrency_" + UUID.randomUUID() + ";mode=MySQL;DB_CLOSE_DELAY=-1");
        database.initialize().join();
        executor = new AsyncExecutor("Test-Claim-Worker", 2);
        playerSyncExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "Test-Player-Sync");
            thread.setDaemon(true);
            return thread;
        });

        UUID playerId = UUID.randomUUID();
        receiverPlayer = Mockito.mock(Player.class);
        when(receiverPlayer.getUniqueId()).thenReturn(playerId);
        when(receiverPlayer.getName()).thenReturn("Receiver");
        doAnswer(_ -> {
            int callIndex = applyInvocations.incrementAndGet();
            RuntimeException ex = failOnNextApply.getAndSet(null);
            if (ex != null) {
                throw ex;
            }
            if (failOnApplyIndex.get() == callIndex) {
                throw new IllegalStateException("simulated apply failure on call " + callIndex);
            }
            return null;
        }).when(receiverPlayer).give(any(ItemStack.class));

        TestPlayerRuntime playerRuntime = new TestPlayerRuntime().withSyncRunner((_, task) -> playerSyncExecutor.execute(() -> {
            Runnable hook = beforePlayerSyncHook.get();
            if (hook != null) {
                hook.run();
            }
            task.run();
        }));
        playerRuntime.register(receiverPlayer);
        receiverUser = new PlayerMailUser(receiverPlayer, Key.key("minecraft", "receiver"));
        database.registerTestUser(receiverUser);

        mailService = new MailServiceImpl(
                database,
                mapper,
                executor,
                Config::new,
                () -> false,
                event -> {
                    if (event instanceof AttachmentClaimEvent claimEvent
                            && cancelledAttachmentIds.contains(claimEvent.attachment().id())) {
                        claimEvent.setCancelled(true);
                    }
                },
                playerRuntime,
                Messages::new,
                MailServiceImpl.EconomyOperations.defaultFromExtensions(),
                (amount, expireDuration) -> { var att = net.sabafly.mailbox.common.mail.attachments.CommonCurrencyAttachment.createNew(java.math.BigDecimal.valueOf(amount), null); att.setExpireDuration(expireDuration); return att; },
                _ -> {});
    }

    @AfterEach
    void tearDown() {
        beforePlayerSyncHook.set(null);
        playerSyncExecutor.shutdown();
        try {
            if (!playerSyncExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                playerSyncExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            playerSyncExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        executor.shutdown();
        database.closeAsync().join();
    }

    @Test
    void concurrentSingleClaimsInvokeApplyAtMostOnce() throws Exception {
        LocalDateTime now = LocalDateTime.now();
        CommonAttachment<?> attachment = new ItemAttachment(
                UUID.randomUUID(), "Diamond", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(1), dummyIcon);
        MailImpl mail = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiverUser,
                "Prize", "body", List.of(attachment), false, now);
        database.createMail(mapper.toStoredMail(mail));

        CountDownLatch enteredSync = new CountDownLatch(1);
        CountDownLatch releaseSync = new CountDownLatch(1);
        AtomicBoolean releasedInTime = new AtomicBoolean(false);
        beforePlayerSyncHook.set(() -> {
            enteredSync.countDown();
            try {
                releasedInTime.set(releaseSync.await(10, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        try {
            CompletableFuture<Boolean> first = mailService.claimAttachment(receiverPlayer.getUniqueId(), mail.id(), attachment.getId());
            assertTrue(enteredSync.await(10, TimeUnit.SECONDS));

            // Second concurrent claim arrives while the first is still inside runPlayerSync
            CompletableFuture<Boolean> second = mailService.claimAttachment(receiverPlayer.getUniqueId(), mail.id(), attachment.getId());

            // Second must fail immediately with already claimed without waiting for first to finish apply()
            CompletionException secondErr = assertThrows(CompletionException.class,
                    () -> second.orTimeout(10, TimeUnit.SECONDS).join());
            assertInstanceOf(MailException.class, secondErr.getCause());
            assertTrue(secondErr.getCause().getMessage().contains("already claimed"));

            releaseSync.countDown();
            assertTrue(first.orTimeout(10, TimeUnit.SECONDS).join());
            assertTrue(releasedInTime.get());
            assertEquals(1, applyInvocations.get());
            assertTrue(database.getMailAttachment(attachment.getId()).orElseThrow().received());
        } finally {
            releaseSync.countDown();
            beforePlayerSyncHook.set(null);
        }
    }

    @Test
    void concurrentSingleAndBulkClaimsInvokeApplyAtMostOnce() throws Exception {
        LocalDateTime now = LocalDateTime.now();
        CommonAttachment<?> attachment = new ItemAttachment(
                UUID.randomUUID(), "Emerald", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(1), dummyIcon);
        MailImpl mail = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiverUser,
                "BulkRace", "body", List.of(attachment), false, now);
        database.createMail(mapper.toStoredMail(mail));

        CountDownLatch enteredSync = new CountDownLatch(1);
        CountDownLatch releaseSync = new CountDownLatch(1);
        AtomicBoolean armed = new AtomicBoolean(true);
        AtomicBoolean releasedInTime = new AtomicBoolean(false);
        beforePlayerSyncHook.set(() -> {
            if (armed.compareAndSet(true, false)) {
                enteredSync.countDown();
                try {
                    releasedInTime.set(releaseSync.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });

        try {
            CompletableFuture<Boolean> singleFuture = mailService.claimAttachment(
                    receiverPlayer.getUniqueId(), mail.id(), attachment.getId());
            assertTrue(enteredSync.await(10, TimeUnit.SECONDS));

            CompletableFuture<BulkClaimResult> bulkFuture = mailService.claimAllAttachments(
                    receiverPlayer.getUniqueId(), List.of(mail.id()));

            BulkClaimResult bulkResult = bulkFuture.orTimeout(10, TimeUnit.SECONDS).join();
            assertEquals(0, bulkResult.attachmentsClaimed());

            releaseSync.countDown();
            assertTrue(singleFuture.orTimeout(10, TimeUnit.SECONDS).join());
            assertTrue(releasedInTime.get());
            assertEquals(1, applyInvocations.get());
            assertTrue(database.getMailAttachment(attachment.getId()).orElseThrow().received());
        } finally {
            releaseSync.countDown();
            beforePlayerSyncHook.set(null);
        }
    }

    @Test
    void cancelledSingleClaimRollsBackReservation() {
        LocalDateTime now = LocalDateTime.now();
        CommonAttachment<?> attachment = new ItemAttachment(
                UUID.randomUUID(), "Cancellable", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(1), dummyIcon);
        MailImpl mail = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiverUser,
                "CancelTest", "body", List.of(attachment), false, now);
        database.createMail(mapper.toStoredMail(mail));

        cancelledAttachmentIds.add(attachment.getId());
        assertFalse(mailService.claimAttachment(receiverPlayer.getUniqueId(), mail.id(), attachment.getId()).join());
        assertEquals(0, applyInvocations.get());
        assertFalse(database.getMailAttachment(attachment.getId()).orElseThrow().received());

        // Subsequent claim succeeds once cancellation is lifted
        cancelledAttachmentIds.remove(attachment.getId());
        assertTrue(mailService.claimAttachment(receiverPlayer.getUniqueId(), mail.id(), attachment.getId()).join());
        assertEquals(1, applyInvocations.get());
        assertTrue(database.getMailAttachment(attachment.getId()).orElseThrow().received());
    }

    @Test
    void throwingApplyInSingleClaimRollsBackReservation() {
        LocalDateTime now = LocalDateTime.now();
        CommonAttachment<?> attachment = new ItemAttachment(
                UUID.randomUUID(), "FailingItem", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(1), dummyIcon);
        MailImpl mail = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiverUser,
                "ThrowTest", "body", List.of(attachment), false, now);
        database.createMail(mapper.toStoredMail(mail));

        failOnNextApply.set(new IllegalStateException("inventory boom"));
        CompletionException err = assertThrows(CompletionException.class,
                () -> mailService.claimAttachment(receiverPlayer.getUniqueId(), mail.id(), attachment.getId()).join());
        assertInstanceOf(IllegalStateException.class, err.getCause());
        assertEquals("inventory boom", err.getCause().getMessage());
        assertFalse(database.getMailAttachment(attachment.getId()).orElseThrow().received());

        // Subsequent claim succeeds cleanly
        assertTrue(mailService.claimAttachment(receiverPlayer.getUniqueId(), mail.id(), attachment.getId()).join());
        assertTrue(database.getMailAttachment(attachment.getId()).orElseThrow().received());
    }

    @Test
    void bulkClaimRollsBackOnlyUnappliedAndCancelledAttachments() {
        LocalDateTime now = LocalDateTime.now();
        CommonAttachment<?> cancelledAtt = new ItemAttachment(
                UUID.randomUUID(), "Att0-Cancelled", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(1), dummyIcon);
        CommonAttachment<?> appliedAtt = new ItemAttachment(
                UUID.randomUUID(), "Att1-Applied", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(1), dummyIcon);
        CommonAttachment<?> failingAtt = new ItemAttachment(
                UUID.randomUUID(), "Att2-Fails", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(1), dummyIcon);
        CommonAttachment<?> unreachedAtt = new ItemAttachment(
                UUID.randomUUID(), "Att3-Unreached", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(1), dummyIcon);

        MailImpl mail = new MailImpl(UUID.randomUUID(), SystemMailUser.SYSTEM_USER, receiverUser,
                "BulkPartialFail", "body", List.of(cancelledAtt, appliedAtt, failingAtt, unreachedAtt), false, now);
        database.createMail(mapper.toStoredMail(mail));

        cancelledAttachmentIds.add(cancelledAtt.getId());
        // 1st apply() call is appliedAtt (succeeds); 2nd apply() call is failingAtt (throws)
        failOnApplyIndex.set(2);

        CompletionException err = assertThrows(CompletionException.class,
                () -> mailService.claimAllAttachments(receiverPlayer.getUniqueId(), List.of(mail.id())).join());
        assertInstanceOf(IllegalStateException.class, err.getCause());

        // Only appliedAtt stays received = true; cancelled, failing, and unreached are rolled back
        assertFalse(database.getMailAttachment(cancelledAtt.getId()).orElseThrow().received());
        assertTrue(database.getMailAttachment(appliedAtt.getId()).orElseThrow().received());
        assertFalse(database.getMailAttachment(failingAtt.getId()).orElseThrow().received());
        assertFalse(database.getMailAttachment(unreachedAtt.getId()).orElseThrow().received());

        // Retrying bulk claim after clearing cancellation and failure claims the remaining 3 attachments
        cancelledAttachmentIds.clear();
        failOnApplyIndex.set(-1);
        BulkClaimResult retryResult = mailService.claimAllAttachments(receiverPlayer.getUniqueId(), List.of(mail.id())).join();
        assertEquals(3, retryResult.attachmentsClaimed());
        assertEquals(1, retryResult.mailsAffected());
        assertEquals(0, retryResult.attachmentsSkipped());
        assertTrue(database.getMailAttachment(cancelledAtt.getId()).orElseThrow().received());
        assertTrue(database.getMailAttachment(appliedAtt.getId()).orElseThrow().received());
        assertTrue(database.getMailAttachment(failingAtt.getId()).orElseThrow().received());
        assertTrue(database.getMailAttachment(unreachedAtt.getId()).orElseThrow().received());
    }

    private static final class TestH2 extends H2DataStore {
        private final Map<UUID, MailUser> registered = new ConcurrentHashMap<>();

        private TestH2(String jdbcUrl) {
            super(jdbcUrl, Runnable::run);
        }

        private void registerTestUser(MailUser user) {
            registered.put(user.id(), user);
            getOrCreateUser(user);
        }

        @Override
        public @Nullable <U extends MailUser> U getUser(@Nullable UUID uuid) {
            if (uuid != null && registered.containsKey(uuid)) {
                @SuppressWarnings("unchecked")
                U found = (U) registered.get(uuid);
                return found;
            }
            return super.getUser(uuid);
        }

        @Override
        protected Map<UUID, MailUser> loadUsersByIds(Connection conn, Collection<UUID> ids) throws SQLException {
            Map<UUID, MailUser> result = new HashMap<>();
            List<UUID> missing = new ArrayList<>();
            for (UUID id : ids) {
                MailUser cached = registered.get(id);
                if (cached != null) {
                    result.put(id, cached);
                } else {
                    missing.add(id);
                }
            }
            if (!missing.isEmpty()) {
                result.putAll(super.loadUsersByIds(conn, missing));
            }
            return result;
        }
    }
}
