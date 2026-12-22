package net.sabafly.mailbox.paper.service;

import net.sabafly.mailbox.common.service.MailServiceImpl;

import net.sabafly.mailbox.paper.TestStorageMappers;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.common.concurrent.AsyncExecutor;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailbox.common.configuration.Config;
import net.sabafly.mailbox.common.configuration.Messages;
import net.sabafly.mailbox.paper.database.ItemCodec;
import net.sabafly.mailbox.common.storage.h2.H2DataStore;
import net.sabafly.mailbox.common.storage.StorageMapper;
import net.sabafly.mailbox.api.storage.StoredMail;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.mail.MailImpl;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.common.mail.attachments.CommonCommandAttachment;
import net.sabafly.mailbox.paper.mail.attachments.ItemAttachment;
import net.sabafly.mailbox.api.attachment.MailAttachment;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailMetadataKeys;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.BulkClaimResult;
import net.sabafly.mailbox.api.query.BulkOperationResult;
import net.sabafly.mailbox.api.query.MailQuery;
import org.bukkit.entity.Player;
import net.sabafly.mailbox.api.event.MailBoxEvent;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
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
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

class MailServiceAdminTest {

    private TestH2 database;
    private StorageMapper mapper;
    private AsyncExecutor executor;
    private Config config;
    private AtomicBoolean vaultEnabled;
    private TestPlayerRuntime playerRuntime;
    private MailServiceImpl mailService;

    private ItemStack dummyIcon;
    private Player adminPlayer;
    private Player senderPlayer;
    private Player targetPlayer;
    private PlayerMailUser senderUser;
    private PlayerMailUser targetUser;
    private List<ItemStack> givenItems;
    private List<MailBoxEvent> firedEvents;

    @BeforeEach
    void setUp() {
        playerRuntime = new TestPlayerRuntime();
        dummyIcon = Mockito.mock(ItemStack.class);
        when(dummyIcon.clone()).thenReturn(dummyIcon);
        when(dummyIcon.serializeAsBytes()).thenReturn("ITEM".getBytes(StandardCharsets.UTF_8));

        ItemCodec stubCodec = new ItemCodec() {
            @Override
            public byte[] serialize(ItemStack item) {
                return "ITEM".getBytes(StandardCharsets.UTF_8);
            }

            @Override
            public ItemStack deserialize(byte[] bytes) {
                return dummyIcon;
            }

            @Override
            public byte[] fallbackPreviewBytes() {
                return "FALLBACK".getBytes(StandardCharsets.UTF_8);
            }
        };

        mapper = TestStorageMappers.mapper(stubCodec);
        database = new TestH2("jdbc:h2:mem:admin_test_" + UUID.randomUUID() + ";mode=MySQL;DB_CLOSE_DELAY=-1");
        database.initialize().join();
        executor = new AsyncExecutor("Admin-Test-Worker", 2);
        config = new Config();
        vaultEnabled = new AtomicBoolean(true);
        givenItems = new ArrayList<>();
        firedEvents = new ArrayList<>();

        MailServiceImpl.EconomyOperations economyOps = new MailServiceImpl.EconomyOperations() {
            @Override
            public boolean has(UUID playerId, double amount) {
                return true;
            }

            @Override
            public boolean withdraw(UUID playerId, double amount) {
                return true;
            }

            @Override
            public boolean deposit(UUID playerId, double amount) {
                return true;
            }

            @Override
            public String format(double amount) {
                return String.format("$%.2f", amount);
            }
        };

        mailService = new MailServiceImpl(
                database,
                mapper,
                executor,
                () -> config,
                vaultEnabled::get,
                firedEvents::add,
                playerRuntime,
                Messages::new,
                economyOps,
                (amount, expireDuration) -> { var att = net.sabafly.mailbox.common.mail.attachments.CommonCurrencyAttachment.createNew(java.math.BigDecimal.valueOf(amount), null); att.setExpireDuration(expireDuration); return att; },
                _ -> {});

        adminPlayer = createMockPlayer(UUID.randomUUID(), "AdminUser");
        senderPlayer = createMockPlayer(UUID.randomUUID(), "SenderUser");
        targetPlayer = createMockPlayer(UUID.randomUUID(), "TargetUser");
        senderUser = new PlayerMailUser(senderPlayer, Key.key("minecraft", "senderuser"));
        targetUser = new PlayerMailUser(targetPlayer, Key.key("minecraft", "targetuser"));
        database.registerTestUser(senderUser);
        database.registerTestUser(targetUser);
    }

    @AfterEach
    void tearDown() {
        executor.shutdown();
        database.closeAsync().join();
    }

    private Player createMockPlayer(UUID id, String name) {
        Player player = Mockito.mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn(name);
        when(player.hasPermission(ArgumentMatchers.anyString())).thenReturn(true);
        when(player.permissionValue(ArgumentMatchers.anyString())).thenReturn(TriState.TRUE);
        doAnswer(inv -> {
            ItemStack item = inv.getArgument(0);
            givenItems.add(item);
            return null;
        }).when(player).give(any(ItemStack.class));
        return playerRuntime.register(player);
    }

    @Test
    void adminDeleteAndBulkDeleteForceRemovesProtectedMails() {
        LocalDateTime now = LocalDateTime.now();
        CommonAttachment<?> unclaimedAtt = new ItemAttachment(
                UUID.randomUUID(), "Diamond", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(7), dummyIcon);
        CommonAttachment<?> pendingCodAtt = new ItemAttachment(
                UUID.randomUUID(), "CodItem", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(7), dummyIcon);

        MailImpl withAtt = new MailImpl(UUID.randomUUID(), senderUser, targetUser, "AttMail", "body",
                List.of(unclaimedAtt), false, now);
        MailImpl pendingCod = new MailImpl(UUID.randomUUID(), senderUser, targetUser, "CodMail", "body",
                List.of(pendingCodAtt), false, now, 100.0, CodStatus.PENDING, now.plusDays(1), null);
        MailImpl extraAtt = new MailImpl(UUID.randomUUID(), senderUser, targetUser, "ExtraMail", "body",
                List.of(new ItemAttachment(UUID.randomUUID(), "Gold", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(7),
                        dummyIcon)),
                false, now);

        database.createMail(mapper.toStoredMail(withAtt));
        database.createMail(mapper.toStoredMail(pendingCod));
        database.createMail(mapper.toStoredMail(extraAtt));

        assertTrue(mailService.adminDelete("CONSOLE", withAtt.id(), true).join());
        assertTrue(mailService.findById(withAtt.id()).join().isEmpty());

        BulkOperationResult bulk = mailService.adminDeleteBulk(
                "CONSOLE", targetUser, List.of(pendingCod.id(), extraAtt.id()), true).join();
        assertEquals(2, bulk.succeeded());
        assertEquals(0, bulk.skipped());
        assertTrue(database.queryMails(targetUser, MailQuery.defaultQuery()).isEmpty());
    }

    @Test
    void adminSetReadAndSetReadBulkToggleState() {
        LocalDateTime now = LocalDateTime.now();
        MailImpl m1 = new MailImpl(UUID.randomUUID(), senderUser, targetUser, "M1", "b1", List.of(), false, now);
        MailImpl m2 = new MailImpl(UUID.randomUUID(), senderUser, targetUser, "M2", "b2", List.of(), false, now);
        database.createMail(mapper.toStoredMail(m1));
        database.createMail(mapper.toStoredMail(m2));

        Mail updated = mailService.adminSetRead("CONSOLE", m1.id(), true).join();
        assertTrue(updated.read());

        BulkOperationResult bulkRead = mailService.adminSetReadBulk(
                "CONSOLE", targetUser, List.of(m1.id(), m2.id()), true).join();
        assertEquals(1, bulkRead.succeeded());
        assertEquals(1, bulkRead.skipped());

        BulkOperationResult bulkUnread = mailService.adminSetReadBulk(
                "CONSOLE", targetUser, List.of(m1.id(), m2.id()), false).join();
        assertEquals(2, bulkUnread.succeeded());
        assertFalse(mailService.findById(m1.id()).join().orElseThrow().read());
        assertFalse(mailService.findById(m2.id()).join().orElseThrow().read());
    }

    @Test
    void adminClaimAttachmentConfiscatesToAdminAndRejectsPendingCod() {
        LocalDateTime now = LocalDateTime.now();
        CommonAttachment<?> att1 = new ItemAttachment(
                UUID.randomUUID(), "Gem1", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(7), dummyIcon);
        CommonAttachment<?> att2 = new ItemAttachment(
                UUID.randomUUID(), "Gem2", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(7), dummyIcon);
        CommonAttachment<?> codAtt = new ItemAttachment(
                UUID.randomUUID(), "LockedCod", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(7), dummyIcon);

        MailImpl normalMail = new MailImpl(UUID.randomUUID(), senderUser, targetUser, "Normal", "b",
                List.of(att1, att2), false, now);
        MailImpl codMail = new MailImpl(UUID.randomUUID(), senderUser, targetUser, "COD", "b",
                List.of(codAtt), false, now, 50.0, CodStatus.PENDING, now.plusDays(1), null);
        database.createMail(mapper.toStoredMail(normalMail));
        database.createMail(mapper.toStoredMail(codMail));

        assertTrue(mailService.adminClaimAttachment(adminPlayer.getUniqueId(), normalMail.id(), att1.getId()).join());
        assertEquals(1, givenItems.size());
        assertTrue(mailService.findById(normalMail.id()).join().orElseThrow().attachments().getFirst().claimed());

        CompletionException codErr = assertThrows(CompletionException.class,
                () -> mailService.adminClaimAttachment(adminPlayer.getUniqueId(), codMail.id(), codAtt.getId()).join());
        assertInstanceOf(MailException.class, codErr.getCause());

        BulkClaimResult bulk = mailService.adminClaimAllAttachments(
                adminPlayer.getUniqueId(), targetUser, List.of(normalMail.id(), codMail.id())).join();
        assertEquals(1, bulk.attachmentsClaimed());
        assertEquals(1, bulk.mailsAffected());
        assertEquals(1, bulk.attachmentsSkipped());
        assertEquals(2, givenItems.size());
    }

    @Test
    void adminResetAndRemoveAttachmentsPersistCorrectly() {
        LocalDateTime now = LocalDateTime.now();
        CommonAttachment<?> claimed = new ItemAttachment(
                UUID.randomUUID(), "Claimed", true, AttachmentIcon.defaultIcon(), now.minusDays(2), Duration.ofDays(1), dummyIcon);
        CommonAttachment<?> expired = new CommonCommandAttachment(
                UUID.randomUUID(), "Expired", false, AttachmentIcon.defaultIcon(), now.minusDays(2), Duration.ofHours(1), "say hi");
        CommonAttachment<?> toRemove = new CommonCommandAttachment(
                UUID.randomUUID(), "RemoveMe", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(1), "say bye");

        MailImpl mail = new MailImpl(UUID.randomUUID(), senderUser, targetUser, "ResetTest", "b",
                List.of(claimed, expired, toRemove), false, now);
        database.createMail(mapper.toStoredMail(mail));

        // Single reset with new expire duration restores claimability
        Mail afterSingle = mailService.adminResetAttachment(
                "CONSOLE", mail.id(), claimed.getId(), Duration.ofDays(5)).join();
        MailAttachment<?> resetClaimed = afterSingle.attachments().stream()
                .filter(a -> a.id().equals(claimed.getId())).findFirst().orElseThrow();
        assertFalse(resetClaimed.claimed());
        assertFalse(resetClaimed.expired());
        assertTrue(resetClaimed.canClaim());

        // Reset all resets expired attachment too
        Mail afterAll = mailService.adminResetAllAttachments("CONSOLE", mail.id()).join();
        assertTrue(afterAll.attachments().stream().allMatch(MailAttachment::canClaim));

        // Remove single attachment deletes only that one
        Mail afterRemove = mailService.adminRemoveAttachment("CONSOLE", mail.id(), toRemove.getId()).join();
        assertEquals(2, afterRemove.attachments().size());
        assertTrue(afterRemove.attachments().stream().noneMatch(a -> a.id().equals(toRemove.getId())));
    }

    @Test
    void adminForceCancelCodSupportsReturnAndVoidAndPreventsDoubleCancel() {
        LocalDateTime now = LocalDateTime.now();
        CommonAttachment<?> attReturn = new ItemAttachment(
                UUID.randomUUID(), "ReturnSword", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(7), dummyIcon);
        CommonAttachment<?> attVoid = new ItemAttachment(
                UUID.randomUUID(), "VoidSword", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(7), dummyIcon);

        MailImpl codReturnMail = new MailImpl(UUID.randomUUID(), senderUser, targetUser, "CodReturn", "b",
                List.of(attReturn), false, now, 100.0, CodStatus.PENDING, now.plusDays(1), null);
        MailImpl codVoidMail = new MailImpl(UUID.randomUUID(), senderUser, targetUser, "CodVoid", "b",
                List.of(attVoid), false, now, 100.0, CodStatus.PENDING, now.plusDays(1), null);
        database.createMail(mapper.toStoredMail(codReturnMail));
        database.createMail(mapper.toStoredMail(codVoidMail));

        Mail cancelledReturn = mailService.adminForceCancelCod("CONSOLE", codReturnMail.id(), true).join();
        assertEquals(CodStatus.REJECTED, cancelledReturn.codStatus());
        List<StoredMail> senderInbox = database.queryMails(senderUser, MailQuery.defaultQuery());
        assertEquals(1, senderInbox.size());
        assertEquals(MailMetadataKeys.SOURCE_COD_RETURN,
                senderInbox.getFirst().metadata().getString(MailMetadataKeys.SOURCE).orElseThrow());

        // Double cancel fails
        CompletionException secondErr = assertThrows(CompletionException.class,
                () -> mailService.adminForceCancelCod("CONSOLE", codReturnMail.id(), true).join());
        assertInstanceOf(MailException.class, secondErr.getCause());

        // Void cancel transitions without sending return mail
        Mail cancelledVoid = mailService.adminForceCancelCod("CONSOLE", codVoidMail.id(), false).join();
        assertEquals(CodStatus.REJECTED, cancelledVoid.codStatus());
        assertEquals(1, database.queryMails(senderUser, MailQuery.defaultQuery()).size());
    }

    @Test
    void adminEditMailUpdatesSubjectAndContentWithoutTouchingAttachmentsOrMetadata() {
        LocalDateTime now = LocalDateTime.now();
        Key customKey = Key.key("shop", "order_id");
        CommonAttachment<?> att = new CommonCommandAttachment(
                UUID.randomUUID(), "KeepAtt", false, AttachmentIcon.defaultIcon(), now, Duration.ofDays(1), "say ok");
        MailImpl mail = new MailImpl(UUID.randomUUID(), senderUser, targetUser, "OldSub", "OldContent",
                List.of(att), false, now, 0.0, CodStatus.NONE, null, null,
                MailMetadata.of(customKey, "ORD-42"));
        database.createMail(mapper.toStoredMail(mail));

        Mail updated = mailService.adminEditMail("CONSOLE", mail.id(), "NewSub", "NewContent").join();
        assertEquals("NewSub", updated.subject());
        assertEquals("NewContent", updated.content());

        Mail reloaded = mailService.findById(mail.id()).join().orElseThrow();
        assertEquals("NewSub", reloaded.subject());
        assertEquals("NewContent", reloaded.content());
        assertEquals(1, reloaded.attachments().size());
        assertEquals("ORD-42", reloaded.metadata().getString(customKey).orElseThrow());

        assertThrows(IllegalArgumentException.class,
                () -> mailService.adminEditMail("CONSOLE", mail.id(), "Sub", "   "));
    }

    @Test
    void adminSendMailBypassesMailboxCapacityAndSetsAdminSourceMetadata() {
        config.mail.maxMailCount = 1;
        LocalDateTime now = LocalDateTime.now();
        database.createMail(mapper.toStoredMail(new MailImpl(UUID.randomUUID(), senderUser, targetUser, "Existing", "b",
                List.of(), false, now)));

        Mail sysMail = mailService.adminSendMail(
                "CONSOLE", SystemMailUser.SYSTEM_USER, targetUser, "SysSub", "SysBody", List.of(), 0.0).join();
        assertEquals(SystemMailUser.SYSTEM_UUID, sysMail.sender().id());
        assertEquals(MailMetadataKeys.SOURCE_ADMIN,
                sysMail.metadata().getString(MailMetadataKeys.SOURCE).orElseThrow());

        Mail proxyMail = mailService.adminSendMail(
                "CONSOLE", senderUser, targetUser, "ProxySub", "ProxyBody", List.of(), 0.0).join();
        assertEquals(senderUser.id(), proxyMail.sender().id());
        assertEquals(MailMetadataKeys.SOURCE_ADMIN,
                proxyMail.metadata().getString(MailMetadataKeys.SOURCE).orElseThrow());
        assertEquals(3, database.queryMails(targetUser, MailQuery.defaultQuery()).size());
    }

    @Test
    void adminMetadataOperationsProtectReservedKeys() {
        LocalDateTime now = LocalDateTime.now();
        MailImpl mail = new MailImpl(UUID.randomUUID(), senderUser, targetUser, "Meta", "Body",
                List.of(), false, now, 0.0, CodStatus.NONE, null, null,
                MailMetadata.of(MailMetadataKeys.SOURCE, MailMetadataKeys.SOURCE_PLAYER));
        database.createMail(mapper.toStoredMail(mail));

        Key customKey = Key.key("support", "ticket");
        Mail afterSet = mailService.adminSetMetadata("CONSOLE", mail.id(), customKey, "TKT-99").join();
        assertEquals("TKT-99", afterSet.metadata().getString(customKey).orElseThrow());

        Mail afterRemove = mailService.adminRemoveMetadata("CONSOLE", mail.id(), customKey).join();
        assertTrue(afterRemove.metadata().getString(customKey).isEmpty());

        assertThrows(IllegalArgumentException.class,
                () -> mailService.adminSetMetadata("CONSOLE", mail.id(), MailMetadataKeys.SOURCE, "hacked"));
        assertThrows(IllegalArgumentException.class,
                () -> mailService.adminRemoveMetadata("CONSOLE", mail.id(), MailMetadataKeys.SOURCE));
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
