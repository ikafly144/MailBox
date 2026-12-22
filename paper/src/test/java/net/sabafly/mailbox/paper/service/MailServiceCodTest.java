package net.sabafly.mailbox.paper.service;

import net.sabafly.mailbox.common.service.MailServiceImpl;
import net.sabafly.mailbox.common.service.TemplateServiceImpl;

import net.sabafly.mailbox.paper.TestStorageMappers;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.common.concurrent.AsyncExecutor;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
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
import net.sabafly.mailbox.common.mail.attachments.CommonMessageAttachment;
import net.sabafly.mailbox.common.mail.attachments.CommonUnknownAttachment;
import net.sabafly.mailbox.common.mail.attachments.CommonCurrencyAttachment;
import net.sabafly.mailbox.api.extension.EconomyProvider;
import net.sabafly.mailbox.api.extension.ResolvedCurrency;
import net.sabafly.mailbox.paper.utils.EconomyUtils;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.bukkit.World;
import net.sabafly.mailbox.api.event.MailCodExpireEvent;
import net.sabafly.mailbox.api.event.MailCodPayEvent;
import net.sabafly.mailbox.api.event.MailCodRejectEvent;
import net.sabafly.mailbox.api.event.MailSendEvent;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.CodStatus;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailDraft;
import net.sabafly.mailbox.api.model.MailTemplate;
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
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

class MailServiceCodTest {

    private TestH2 database;
    private StorageMapper mapper;
    private AsyncExecutor executor;
    private Config config;
    private AtomicBoolean vaultEnabled;
    private Map<UUID, Double> balances;
    private List<MailBoxEvent> firedEvents;
    private Consumer<MailBoxEvent> customEventHook;
    private TestPlayerRuntime playerRuntime;
    private MailServiceImpl mailService;
    private TemplateServiceImpl templateService;

    private ItemStack dummyIcon;
    private Player sellerPlayer;
    private Player buyerPlayer;
    private PlayerMailUser sellerUser;
    private PlayerMailUser buyerUser;
    private List<ItemStack> givenItems;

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
        database = new TestH2("jdbc:h2:mem:cod_test_" + UUID.randomUUID() + ";mode=MySQL;DB_CLOSE_DELAY=-1");
        database.initialize().join();
        executor = new AsyncExecutor("COD-Test-Worker", 2);
        config = new Config();
        vaultEnabled = new AtomicBoolean(true);
        balances = new ConcurrentHashMap<>();
        firedEvents = new ArrayList<>();
        customEventHook = _ -> {
        };
        givenItems = new ArrayList<>();

        MailServiceImpl.EconomyOperations economyOps = new MailServiceImpl.EconomyOperations() {
            @Override
            public boolean has(UUID playerId, double amount) {
                return balances.getOrDefault(playerId, 0.0) >= amount;
            }

            @Override
            public boolean withdraw(UUID playerId, double amount) {
                double current = balances.getOrDefault(playerId, 0.0);
                if (current < amount) {
                    return false;
                }
                balances.put(playerId, current - amount);
                return true;
            }

            @Override
            public boolean deposit(UUID playerId, double amount) {
                balances.merge(playerId, amount, Double::sum);
                return true;
            }

            @Override
            public String format(double amount) {
                return String.format("$%.2f", amount);
            }
        };

        MailServiceImpl.PayoutAttachmentFactory payoutFactory = (amount, expireDuration) -> new CommonCommandAttachment(
                "PAYOUT:" + amount, false, AttachmentIcon.defaultIcon(), LocalDateTime.now(), expireDuration, "payout " + amount);

        mailService = new MailServiceImpl(
                database,
                mapper,
                executor,
                () -> config,
                vaultEnabled::get,
                event -> {
                    firedEvents.add(event);
                    customEventHook.accept(event);
                },
                playerRuntime,
                Messages::new,
                economyOps,
                payoutFactory,
                _ -> {});
        templateService = new TemplateServiceImpl(database, mapper, executor, mailService, () -> config, () -> true, _ -> {});

        sellerPlayer = createMockPlayer(UUID.randomUUID(), "seller", true, false);
        buyerPlayer = createMockPlayer(UUID.randomUUID(), "buyer", true, false);
        sellerUser = new PlayerMailUser(sellerPlayer, Key.key("minecraft", "seller"));
        buyerUser = new PlayerMailUser(buyerPlayer, Key.key("minecraft", "buyer"));
        database.registerTestUser(sellerUser);
        database.registerTestUser(buyerUser);

        balances.put(sellerPlayer.getUniqueId(), 1000.0);
        balances.put(buyerPlayer.getUniqueId(), 1000.0);
    }

    @AfterEach
    void tearDown() {
        executor.shutdown();
        database.closeAsync().join();
    }

    private Player createMockPlayer(UUID id, String name, boolean canCodSend, boolean feeBypass) {
        Player player = Mockito.mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn(name);
        when(player.hasPermission("mailbox.cod.send")).thenReturn(canCodSend);
        when(player.hasPermission("mailbox.cod.fee.bypass")).thenReturn(feeBypass);
        when(player.hasPermission("mailbox.mailto.namespace.minecraft")).thenReturn(true);
        when(player.hasPermission("mailbox.mailto.namespace.*")).thenReturn(false);
        when(player.permissionValue("mailbox.mailto.namespace.minecraft")).thenReturn(TriState.TRUE);
        when(player.permissionValue(ArgumentMatchers.startsWith("mailbox.mailto.user."))).thenReturn(TriState.NOT_SET);
        when(player.permissionValue(ArgumentMatchers.startsWith("mailbox.attachment.currency."))).thenReturn(TriState.NOT_SET);
        when(player.permissionValue("mailbox.attachment.currency.*")).thenReturn(TriState.TRUE);
        doAnswer(inv -> {
            ItemStack item = inv.getArgument(0);
            givenItems.add(item);
            return null;
        }).when(player).give(any(ItemStack.class));
        return playerRuntime.register(player);
    }

    private CommonCommandAttachment sampleCommandAttachment(String label) {
        return new CommonCommandAttachment(UUID.randomUUID(), label, false, AttachmentIcon.defaultIcon(), null, Duration.ofDays(7),
                "say " + label);
    }

    private ItemAttachment sampleItemAttachment(String name) {
        return new ItemAttachment(UUID.randomUUID(), name, false, AttachmentIcon.defaultIcon(), LocalDateTime.now(), Duration.ofDays(7),
                dummyIcon);
    }

    private static MailException assertThrowsMailException(MailException.ErrorCode expectedCode, Runnable action) {
        CompletionException ce = assertThrows(CompletionException.class, action::run);
        assertInstanceOf(MailException.class, ce.getCause());
        MailException ex = (MailException) ce.getCause();
        assertEquals(expectedCode, ex.errorCode());
        return ex;
    }

    @Test
    void sendFromPlayerValidatesCodSettingsPermissionsRangeAndFees() {
        config.cod.minPrice = 10.0;
        config.cod.maxPrice = 500.0;
        config.cod.sendFee = 25.0;

        // COD disabled
        config.cod.enabled = false;
        assertThrowsMailException(MailException.ErrorCode.COD_DISABLED, () -> mailService
                .sendFromPlayer(sellerPlayer.getUniqueId(), buyerUser, "Sword", "Buy", List.of(sampleCommandAttachment("S")), 100.0)
                .join());
        config.cod.enabled = true;

        // Missing permission
        when(sellerPlayer.hasPermission("mailbox.cod.send")).thenReturn(false);
        assertThrowsMailException(MailException.ErrorCode.PERMISSION_DENIED, () -> mailService
                .sendFromPlayer(sellerPlayer.getUniqueId(), buyerUser, "Sword", "Buy", List.of(sampleCommandAttachment("S")), 100.0)
                .join());
        when(sellerPlayer.hasPermission("mailbox.cod.send")).thenReturn(true);

        // Out of range
        assertThrowsMailException(MailException.ErrorCode.COD_INVALID_AMOUNT, () -> mailService
                .sendFromPlayer(sellerPlayer.getUniqueId(), buyerUser, "Sword", "Buy", List.of(sampleCommandAttachment("S")), 5.0)
                .join());
        assertThrowsMailException(MailException.ErrorCode.COD_INVALID_AMOUNT, () -> mailService
                .sendFromPlayer(sellerPlayer.getUniqueId(), buyerUser, "Sword", "Buy", List.of(sampleCommandAttachment("S")), 600.0)
                .join());

        // Empty attachments forbidden
        assertThrowsMailException(MailException.ErrorCode.MISSING_REQUIREMENTS,
                () -> mailService.sendFromPlayer(sellerPlayer.getUniqueId(), buyerUser, "Empty", "Buy", List.of(), 100.0).join());

        // Vault attachment forbidden
        CommonCurrencyAttachment vaultAtt = new CommonCurrencyAttachment("50", false, AttachmentIcon.defaultIcon(), null, Duration.ofDays(7),
                new BigDecimal("50.0"), null);
        assertThrowsMailException(MailException.ErrorCode.COD_INVALID_AMOUNT, () -> mailService
                .sendFromPlayer(sellerPlayer.getUniqueId(), buyerUser, "Cash", "Buy", List.of(vaultAtt), 100.0).join());

        // Cancelled MailSendEvent refunds sendFee
        customEventHook = event -> {
            if (event instanceof MailSendEvent mse) {
                mse.setCancelled(true);
            }
        };
        assertThrowsMailException(MailException.ErrorCode.CANCELLED, () -> mailService.sendFromPlayer(sellerPlayer.getUniqueId(),
                buyerUser, "Cancelled", "Buy", List.of(sampleCommandAttachment("S")), 100.0).join());
        assertEquals(1000.0, balances.get(sellerPlayer.getUniqueId()), 0.001);
        customEventHook = _ -> {
        };

        // Successful send deducts sendFee
        Mail sent = mailService
                .sendFromPlayer(sellerPlayer.getUniqueId(), buyerUser, "Diamond", "Buy", List.of(sampleCommandAttachment("D")), 100.0)
                .join();
        assertEquals(CodStatus.PENDING, sent.codStatus());
        assertEquals(100.0, sent.codPrice(), 0.001);
        assertNotNull(sent.codExpiresAt());
        assertEquals(975.0, balances.get(sellerPlayer.getUniqueId()), 0.001);

        // Bypass fee permission waives sendFee
        when(sellerPlayer.hasPermission("mailbox.cod.fee.bypass")).thenReturn(true);
        mailService.sendFromPlayer(sellerPlayer.getUniqueId(), buyerUser, "Diamond2", "Buy", List.of(sampleCommandAttachment("D2")),
                100.0).join();
        assertEquals(975.0, balances.get(sellerPlayer.getUniqueId()), 0.001);
    }

    @Test
    void payCodChargesBuyerResetsAttachmentTimeSendsPayoutMailAndUnlocksClaim() {
        config.cod.taxRate = 10.0;

        MailImpl codMail = new MailImpl(
                UUID.randomUUID(),
                sellerUser,
                buyerUser,
                "Rare Item",
                "Pay to claim",
                List.of(sampleItemAttachment("RareSword")),
                false,
                LocalDateTime.now().minusDays(2),
                200.0,
                CodStatus.PENDING,
                LocalDateTime.now().plusDays(1),
                null);
        database.createMail(mapper.toStoredMail(codMail));

        // Before paying, claiming is blocked
        assertThrowsMailException(MailException.ErrorCode.COD_PAYMENT_REQUIRED, () -> mailService
                .claimAttachment(buyerPlayer.getUniqueId(), codMail.id(), codMail.attachments().getFirst().id()).join());

        Mail paid = mailService.payCod(buyerPlayer.getUniqueId(), codMail.id()).join();
        assertEquals(CodStatus.PAID, paid.codStatus());
        assertNotNull(paid.codPaidAt());
        assertEquals(800.0, balances.get(buyerPlayer.getUniqueId()), 0.001);

        // Seller receives payout mail (200 - 10% tax = 180)
        List<StoredMail> sellerMails = database.queryMails(sellerUser, MailQuery.defaultQuery());
        assertEquals(1, sellerMails.size());
        MailImpl payoutMail = mapper.fromStoredMail(sellerMails.getFirst());
        assertEquals(SystemMailUser.SYSTEM_USER.id(), payoutMail.sender().id());
        assertEquals(1, payoutMail.attachments().size());
        assertTrue(payoutMail.attachments().getFirst().name().contains("180"));
        assertTrue(firedEvents.stream().anyMatch(MailCodPayEvent.class::isInstance));

        // Buyer can now claim the unlocked item attachment
        Boolean claimed = mailService.claimAttachment(buyerPlayer.getUniqueId(), codMail.id(), paid.attachments().getFirst().id())
                .join();
        assertTrue(claimed);
        assertEquals(1, givenItems.size());
    }

    @Test
    void payCodHandlesInsufficientFundsCancelledEventAndConcurrentCasRefund() {
        Mail codMail = mailService.send(MailDraft.builder()
                .sender(sellerUser)
                .receiver(buyerUser)
                .subject("Expensive")
                .content("Body")
                .addAttachment(sampleItemAttachment("Item"))
                .codPrice(300.0)
                .build()).join();

        // Wrong player cannot pay
        assertThrowsMailException(MailException.ErrorCode.PERMISSION_DENIED,
                () -> mailService.payCod(sellerPlayer.getUniqueId(), codMail.id()).join());

        // Insufficient funds
        balances.put(buyerPlayer.getUniqueId(), 50.0);
        assertThrowsMailException(MailException.ErrorCode.INSUFFICIENT_FUNDS,
                () -> mailService.payCod(buyerPlayer.getUniqueId(), codMail.id()).join());
        balances.put(buyerPlayer.getUniqueId(), 1000.0);

        // Cancelled MailCodPayEvent leaves balance untouched
        customEventHook = event -> {
            if (event instanceof MailCodPayEvent payEvent) {
                payEvent.setCancelled(true);
            }
        };
        assertThrowsMailException(MailException.ErrorCode.CANCELLED,
                () -> mailService.payCod(buyerPlayer.getUniqueId(), codMail.id()).join());
        assertEquals(1000.0, balances.get(buyerPlayer.getUniqueId()), 0.001);

        // Concurrent state transition between withdrawal and CAS triggers automatic
        // refund
        customEventHook = event -> {
            if (event instanceof MailCodPayEvent) {
                database.transitionCodStatus(codMail.id(), CodStatus.PENDING, CodStatus.EXPIRED, null, null);
            }
        };
        assertThrowsMailException(MailException.ErrorCode.COD_STATE_INVALID,
                () -> mailService.payCod(buyerPlayer.getUniqueId(), codMail.id()).join());
        assertEquals(1000.0, balances.get(buyerPlayer.getUniqueId()), 0.001);
    }

    @Test
    void rejectCodReturnsAttachmentsToSellerAndAllowsDelete() {
        Mail codMail = mailService.send(MailDraft.builder()
                .sender(sellerUser)
                .receiver(buyerUser)
                .subject("RejectedItem")
                .content("Body")
                .addAttachment(sampleItemAttachment("Shield"))
                .codPrice(120.0)
                .build()).join();

        Mail rejected = mailService.rejectCod(buyerPlayer.getUniqueId(), codMail.id()).join();
        assertEquals(CodStatus.REJECTED, rejected.codStatus());
        assertTrue(firedEvents.stream().anyMatch(MailCodRejectEvent.class::isInstance));

        // Seller receives return mail with cloned attachment
        List<StoredMail> sellerInbox = database.queryMails(sellerUser, MailQuery.defaultQuery());
        assertEquals(1, sellerInbox.size());
        assertEquals(1, sellerInbox.getFirst().attachments().size());
        assertEquals(CodStatus.NONE, sellerInbox.getFirst().codStatus());

        // Claiming from rejected mail is forbidden, but deleting it is allowed
        assertThrowsMailException(MailException.ErrorCode.COD_STATE_INVALID, () -> mailService
                .claimAttachment(buyerPlayer.getUniqueId(), codMail.id(), codMail.attachments().getFirst().id()).join());
        assertTrue(mailService.delete(codMail.id(), false).join());
    }

    @Test
    void processExpiredCodMailsReturnsOverdueOnlyOnce() {
        LocalDateTime now = LocalDateTime.now();
        MailImpl overdue = new MailImpl(
                UUID.randomUUID(),
                sellerUser,
                buyerUser,
                "Overdue",
                "Body",
                List.of(sampleItemAttachment("Axe")),
                false,
                now.minusDays(4),
                90.0,
                CodStatus.PENDING,
                now.minusMinutes(1),
                null);
        MailImpl active = new MailImpl(
                UUID.randomUUID(),
                sellerUser,
                buyerUser,
                "Active",
                "Body",
                List.of(sampleItemAttachment("Pick")),
                false,
                now,
                90.0,
                CodStatus.PENDING,
                now.plusDays(1),
                null);
        database.createMail(mapper.toStoredMail(overdue));
        database.createMail(mapper.toStoredMail(active));

        int count = mailService.processExpiredCodMails();
        assertEquals(1, count);
        assertEquals(0, mailService.processExpiredCodMails());

        assertEquals(CodStatus.EXPIRED, database.getMail(overdue.id()).orElseThrow().codStatus());
        assertEquals(CodStatus.PENDING, database.getMail(active.id()).orElseThrow().codStatus());
        assertTrue(firedEvents.stream().anyMatch(MailCodExpireEvent.class::isInstance));

        List<StoredMail> sellerInbox = database.queryMails(sellerUser, MailQuery.defaultQuery());
        assertEquals(1, sellerInbox.size());
        assertEquals(1, sellerInbox.getFirst().attachments().size());
    }

    @Test
    void bulkClaimBulkDeleteAndSingleDeleteProtectPendingCodMails() {
        Mail pendingCod = mailService.send(MailDraft.builder()
                .sender(sellerUser)
                .receiver(buyerUser)
                .subject("PendingCOD")
                .content("Body")
                .addAttachment(sampleItemAttachment("LockedSword"))
                .codPrice(50.0)
                .build()).join();

        Mail normalWithItem = mailService.send(MailDraft.builder()
                .sender(sellerUser)
                .receiver(buyerUser)
                .subject("Gift")
                .content("Body")
                .addAttachment(sampleItemAttachment("FreeApple"))
                .build()).join();

        // Single non-forced delete fails on pending COD
        assertThrowsMailException(MailException.ErrorCode.COD_PAYMENT_REQUIRED,
                () -> mailService.delete(pendingCod.id(), false).join());

        // Bulk claim skips pending COD and claims normal mail
        BulkClaimResult claimResult = mailService
                .claimAllAttachments(buyerPlayer.getUniqueId(), List.of(pendingCod.id(), normalWithItem.id())).join();
        assertEquals(1, claimResult.mailsAffected());
        assertEquals(1, claimResult.attachmentsClaimed());
        assertEquals(1, claimResult.attachmentsSkipped());
        assertEquals(1, givenItems.size());

        // Bulk delete skips pending COD and deletes now-claimed normal mail
        BulkOperationResult deleteResult = mailService.deleteBulk(List.of(pendingCod.id(), normalWithItem.id()), true)
                .join();
        assertEquals(1, deleteResult.succeeded());
        assertEquals(1, deleteResult.skipped());
        assertEquals(List.of(normalWithItem.id()), deleteResult.affectedIds());
        assertEquals(List.of(pendingCod.id()), deleteResult.skippedIds());
        assertEquals(1000.0, balances.get(buyerPlayer.getUniqueId()), 0.001);
    }

    @Test
    void systemCodMailDoesNotSendPayoutOrReturnMailAndTemplateSupportsCod() {
        MailTemplate template = templateService.create(builder -> builder
                .subject("Shop Offer")
                .content("Buy item")
                .sender(SystemMailUser.SYSTEM_USER)
                .addAttachment(sampleItemAttachment("ShopGem"))
                .codPrice(75.0)).join();
        assertEquals(75.0, template.codPrice());

        Mail delivered = templateService.sendTemplate(template.id(), buyerUser).join();
        assertEquals(CodStatus.PENDING, delivered.codStatus());
        assertEquals(75.0, delivered.codPrice());

        mailService.payCod(buyerPlayer.getUniqueId(), delivered.id()).join();
        assertEquals(925.0, balances.get(buyerPlayer.getUniqueId()), 0.001);
        assertTrue(database.queryMails(SystemMailUser.SYSTEM_USER, MailQuery.defaultQuery()).isEmpty());
    }

    @Test
    void refundsSendFeeEvenWhenVaultDisabledMidFlight() {
        config.mail.mailPrice = 10;
        balances.put(sellerPlayer.getUniqueId(), 100.0);

        customEventHook = event -> {
            if (event instanceof MailSendEvent sendEvent) {
                // Simulate Vault module being disabled after fee withdrawal but before send completes
                vaultEnabled.set(false);
                sendEvent.setCancelled(true);
            }
        };

        assertThrows(CompletionException.class, () -> mailService.sendFromPlayer(
                sellerPlayer.getUniqueId(),
                buyerUser,
                "Test Refund",
                "Body",
                List.of(),
                0.0,
                null).join());

        assertEquals(100.0, balances.get(sellerPlayer.getUniqueId()), 0.001);
    }

    @Test
    void bulkClaimPersistsOpenedAttachmentsEvenWhenLaterAttachmentFails() {
        Mail mail = mailService.send(MailDraft.builder()
                .sender(sellerUser)
                .receiver(buyerUser)
                .subject("Mixed")
                .content("Body")
                .addAttachment(sampleItemAttachment("Diamond"))
                .addAttachment(sampleItemAttachment("Emerald"))
                .build()).join();

        // Fail on the second attachment apply() (simulating a subsequent currency deposit failure)
        doAnswer(invocation -> {
            if (givenItems.size() == 1) {
                throw new IllegalStateException("Simulated deposit failure on second attachment");
            }
            givenItems.add(invocation.getArgument(0));
            return null;
        }).when(buyerPlayer).give(any(ItemStack.class));

        assertThrows(CompletionException.class, () -> mailService
                .claimAllAttachments(buyerPlayer.getUniqueId(), List.of(mail.id())).join());
        assertEquals(1, givenItems.size());
        var reloaded = database.getMail(mail.id()).orElseThrow().attachments();
        // First attachment must already be persisted as opened to prevent item duplication
        assertTrue(reloaded.get(0).received());
        // Failed second attachment must remain unopened
        assertFalse(reloaded.get(1).received());
    }

    @Test
    void refundsSendFeeToOriginalWorldAndSavesCodPayoutCurrencyId() {
        CurrencyId goldId = CurrencyId.parse("vault:gold");
        List<String> withdrawnWorlds = new ArrayList<>();
        List<String> depositedWorlds = new ArrayList<>();
        List<CurrencyId> payoutCurrencies = new ArrayList<>();

        EconomyProvider worldAwareProvider = new EconomyProvider() {
            @Override public String namespace() { return "vault"; }
            @Override public boolean isAvailable() { return true; }
            @Override public String defaultCurrency() { return "gold"; }
            @Override public java.util.Set<String> currencies() { return java.util.Set.of("gold"); }
            @Override public String currencyNamePlural(String c) { return "Gold"; }
            @Override public String format(BigDecimal a, String c) { return a + " Gold"; }
            @Override public boolean has(UUID p, BigDecimal a, String c) { return true; }
            @Override public boolean has(UUID p, @Nullable String w, BigDecimal a, String c) { return true; }
            @Override public boolean withdraw(UUID p, BigDecimal a, String c) { return withdraw(p, null, a, c); }
            @Override public boolean withdraw(UUID p, @Nullable String w, BigDecimal a, String c) {
                withdrawnWorlds.add(w);
                return true;
            }
            @Override public boolean deposit(UUID p, BigDecimal a, String c) { return deposit(p, null, a, c); }
            @Override public boolean deposit(UUID p, @Nullable String w, BigDecimal a, String c) {
                depositedWorlds.add(w);
                return true;
            }
        };
        ResolvedCurrency resolvedGold = new ResolvedCurrency(worldAwareProvider, goldId);

        World worldA = Mockito.mock(World.class);
        World worldB = Mockito.mock(World.class);
        when(worldA.getName()).thenReturn("world_a");
        when(worldB.getName()).thenReturn("world_b");
        when(sellerPlayer.getWorld()).thenReturn(worldA);
        when(buyerPlayer.getWorld()).thenReturn(worldA);

        MailServiceImpl.EconomyOperations ops = new MailServiceImpl.EconomyOperations() {
            @Override public @Nullable ResolvedCurrency capturePrimaryCurrency() { return resolvedGold; }
            @Override public boolean has(UUID p, double a) { return true; }
            @Override public boolean withdraw(UUID p, double a) { fail("Should withdraw via ResolvedCurrency"); return false; }
            @Override public boolean deposit(UUID p, double a) { fail("Should deposit via ResolvedCurrency"); return false; }
            @Override public String format(double a) { return a + " Gold"; }
        };
        MailServiceImpl.PayoutAttachmentFactory payoutFactory = new MailServiceImpl.PayoutAttachmentFactory() {
            @Override public CommonAttachment<?> create(double amount, @Nullable Duration expireDuration) {
                return create(amount, null, expireDuration);
            }
            @Override public CommonAttachment<?> create(double amount, @Nullable CurrencyId currency, @Nullable Duration expireDuration) {
                payoutCurrencies.add(currency);
                CommonCurrencyAttachment att = new CommonCurrencyAttachment(
                        amount + " Gold", false, AttachmentIcon.defaultIcon(), null, expireDuration, BigDecimal.valueOf(amount), currency);
                return att;
            }
        };
        MailServiceImpl service = new MailServiceImpl(
                database,
                mapper, executor, () -> config, vaultEnabled::get,
                event -> {
                    firedEvents.add(event);
                    customEventHook.accept(event);
                },
                playerRuntime, Messages::new, ops, payoutFactory, _ -> {});

        // 1. Send fee refund targets original world_a even if player moved to world_b
        config.mail.mailPrice = 10;
        customEventHook = event -> {
            if (event instanceof MailSendEvent sendEvent) {
                when(sellerPlayer.getWorld()).thenReturn(worldB);
                sendEvent.setCancelled(true);
            }
        };
        assertThrows(CompletionException.class, () -> service.sendFromPlayer(
                sellerPlayer.getUniqueId(), buyerUser, "WorldMove", "Body", List.of(), 0.0, null).join());
        assertEquals(List.of("world_a"), withdrawnWorlds);
        assertEquals(List.of("world_a"), depositedWorlds);

        // 2. COD payout attachment preserves paid CurrencyId
        customEventHook = _ -> {};
        config.mail.mailPrice = 0;
        Mail codMail = service.send(MailDraft.builder()
                .sender(sellerUser)
                .receiver(buyerUser)
                .subject("COD Currency")
                .content("Body")
                .addAttachment(sampleItemAttachment("Gem"))
                .codPrice(50.0)
                .build()).join();
        service.payCod(buyerPlayer.getUniqueId(), codMail.id()).join();
        assertEquals(List.of(goldId), payoutCurrencies);
    }


    @Test
    void sendFromPlayerSnapshotsResolvedCurrencyIdOnDefaultCurrencyAttachment() {
        CurrencyId primaryId = CurrencyId.parse("econ_a:gold");
        CurrencyId explicitId = CurrencyId.parse("econ_b:gems");
        EconomyProvider providerA = Mockito.mock(EconomyProvider.class);
        EconomyProvider providerB = Mockito.mock(EconomyProvider.class);
        when(providerA.has(any(), any(), any())).thenReturn(true);
        when(providerA.withdraw(any(), any(), any(), any())).thenReturn(true);
        when(providerB.has(any(), any(), any())).thenReturn(true);
        when(providerB.withdraw(any(), any(), any(), any())).thenReturn(true);

        ResolvedCurrency resolvedPrimary = new ResolvedCurrency(providerA, primaryId);
        ResolvedCurrency resolvedExplicit = new ResolvedCurrency(providerB, explicitId);

        CommonCurrencyAttachment defaultAtt = new CommonCurrencyAttachment(
                "25 Gold", false, AttachmentIcon.defaultIcon(), null, Duration.ofDays(7), new BigDecimal("25"), null);
        CommonCurrencyAttachment explicitAtt = new CommonCurrencyAttachment(
                "10 Gems", false, AttachmentIcon.defaultIcon(), null, Duration.ofDays(7), new BigDecimal("10"), explicitId);

        config.mail.mailPrice = 0;
        config.mail.attachmentPrice = 0;

        MailServiceImpl.EconomyOperations noopOps = new MailServiceImpl.EconomyOperations() {
            @Override public boolean has(UUID p, double a) { return true; }
            @Override public boolean withdraw(UUID p, double a) { return true; }
            @Override public boolean deposit(UUID p, double a) { return true; }
            @Override public String format(double a) { return String.valueOf(a); }
            @Override public Optional<ResolvedCurrency> resolveCurrency(CurrencyId id) {
                if (id == null) return Optional.of(resolvedPrimary);
                if (explicitId.equals(id)) return Optional.of(resolvedExplicit);
                return Optional.empty();
            }
        };
        MailServiceImpl.PayoutAttachmentFactory noopFactory = (amount, expireDuration) ->
                new CommonCurrencyAttachment(String.valueOf(amount), false, AttachmentIcon.defaultIcon(), null, expireDuration,
                        BigDecimal.valueOf(amount), null);
        MailServiceImpl service = new MailServiceImpl(
                database,
                mapper, executor, () -> config, vaultEnabled::get,
                event -> {
                    firedEvents.add(event);
                    customEventHook.accept(event);
                },
                playerRuntime,
                Messages::new, noopOps, noopFactory, _ -> {});

        Mail sent = service.sendFromPlayer(
                sellerPlayer.getUniqueId(), buyerUser, "Snapshot", "Body",
                List.of(defaultAtt, explicitAtt), 0.0, null).join();

        List<CommonCurrencyAttachment> saved = sent.attachments().stream()
                .filter(CommonCurrencyAttachment.class::isInstance)
                .map(CommonCurrencyAttachment.class::cast)
                .toList();
        assertEquals(2, saved.size());
        assertEquals(primaryId, saved.get(0).content().currency(),
                "Default currency attachment must snapshot the withdrawn CurrencyId");
        assertEquals(explicitId, saved.get(1).content().currency(),
                "Explicit currency attachment must preserve its CurrencyId");
    }


    @Test
    void sendFromPlayerRejectsCurrencyAttachmentWhenCurrencyPermissionDenied() {
        EconomyProvider provider = Mockito.mock(EconomyProvider.class);
        when(provider.has(any(UUID.class), any(BigDecimal.class), anyString())).thenReturn(true);
        when(provider.withdraw(any(UUID.class), any(), any(BigDecimal.class), anyString())).thenReturn(true);

        CurrencyId goldId = CurrencyId.parse("vault2:gold");
        CurrencyId gemsId = CurrencyId.parse("vault2:gems");
        ResolvedCurrency resolvedGold = new ResolvedCurrency(provider, goldId);
        ResolvedCurrency resolvedGems = new ResolvedCurrency(provider, gemsId);

        // Deny only vault2:gems while keeping mailbox.attachment.currency.* = TRUE
        when(sellerPlayer.permissionValue("mailbox.attachment.currency.vault2.gems")).thenReturn(TriState.FALSE);

        CommonCurrencyAttachment deniedAttachment = new CommonCurrencyAttachment(
                "Gems", false, AttachmentIcon.defaultIcon(), null, Duration.ofDays(7),
                new BigDecimal("10"), gemsId);
        CommonCurrencyAttachment allowedAttachment = new CommonCurrencyAttachment(
                "Gold", false, AttachmentIcon.defaultIcon(), null, Duration.ofDays(7),
                new BigDecimal("10"), goldId);

        config.mail.mailPrice = 0;
        config.mail.attachmentPrice = 0;

        MailServiceImpl.EconomyOperations noopOps = new MailServiceImpl.EconomyOperations() {
            @Override public boolean has(UUID p, double a) { return true; }
            @Override public boolean withdraw(UUID p, double a) { return true; }
            @Override public boolean deposit(UUID p, double a) { return true; }
            @Override public String format(double a) { return String.valueOf(a); }
            @Override public Optional<ResolvedCurrency> resolveCurrency(CurrencyId id) {
                if (goldId.equals(id)) return Optional.of(resolvedGold);
                if (gemsId.equals(id)) return Optional.of(resolvedGems);
                return Optional.empty();
            }
        };
        MailServiceImpl.PayoutAttachmentFactory noopFactory = (amount, expireDuration) ->
                new CommonCurrencyAttachment(String.valueOf(amount), false, AttachmentIcon.defaultIcon(), null, expireDuration,
                        BigDecimal.valueOf(amount), null);
        MailServiceImpl service = new MailServiceImpl(
                database,
                mapper, executor, () -> config, vaultEnabled::get,
                event -> {
                    firedEvents.add(event);
                    customEventHook.accept(event);
                },
                playerRuntime,
                Messages::new, noopOps, noopFactory, _ -> {});

        assertThrowsMailException(MailException.ErrorCode.PERMISSION_DENIED, () ->
                service.sendFromPlayer(sellerPlayer.getUniqueId(), buyerUser, "Denied", "body", List.of(deniedAttachment)).join());
        Mockito.verify(provider, Mockito.never()).withdraw(any(UUID.class), any(), any(BigDecimal.class), anyString());

        Mail sent = service.sendFromPlayer(sellerPlayer.getUniqueId(), buyerUser, "Allowed", "body", List.of(allowedAttachment)).join();
        assertEquals(1, sent.attachments().size());
    }

    @Test
    void payCodRejectsMailContainingUnknownAttachmentWithoutCharging() {
        CommonUnknownAttachment unsupported = CommonUnknownAttachment.fromNbt(
                UUID.randomUUID(),
                "Voucher",
                AttachmentType.of("thirdparty", "voucher"),
                false,
                CompoundBinaryTag.builder().putString("code", "ABC").build(),
                AttachmentIcon.defaultIcon(),
                LocalDateTime.now(),
                Duration.ofDays(7));
        MailImpl pendingCod = new MailImpl(
                UUID.randomUUID(),
                sellerUser,
                buyerUser,
                "Unsupported COD",
                "body",
                List.of(unsupported),
                false,
                LocalDateTime.now(),
                150.0,
                CodStatus.PENDING,
                LocalDateTime.now().plusDays(1),
                null);
        database.createMail(mapper.toStoredMail(pendingCod));

        double buyerBalanceBefore = balances.get(buyerPlayer.getUniqueId());
        assertThrowsMailException(MailException.ErrorCode.COD_STATE_INVALID,
                () -> mailService.payCod(buyerPlayer.getUniqueId(), pendingCod.id()).join());
        assertEquals(buyerBalanceBefore, balances.get(buyerPlayer.getUniqueId()));
        assertEquals(CodStatus.PENDING, database.getMail(pendingCod.id()).orElseThrow().codStatus());
    }

    @Test
    void rejectCodReturnsOversizedLegacyAttachmentToSenderWithoutFailing() {
        String oversizedText = "r".repeat(300_000);
        byte[] legacyBytes = oversizedText.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        CommonMessageAttachment oversizedLegacy = CommonMessageAttachment.deserialize(
                UUID.randomUUID(), "HugeLegacyNotice", false, legacyBytes, AttachmentIcon.defaultIcon(), LocalDateTime.now(), Duration.ofDays(7));
        MailImpl pendingCod = new MailImpl(
                UUID.randomUUID(),
                sellerUser,
                buyerUser,
                "Huge Legacy COD",
                "body",
                List.of(oversizedLegacy),
                false,
                LocalDateTime.now(),
                100.0,
                CodStatus.PENDING,
                LocalDateTime.now().plusDays(1),
                null);
        database.createMail(mapper.toStoredMail(pendingCod));

        Mail rejected = mailService.rejectCod(buyerPlayer.getUniqueId(), pendingCod.id()).join();
        assertEquals(CodStatus.REJECTED, rejected.codStatus());

        List<StoredMail> sellerInbox = database.queryMails(sellerUser, MailQuery.defaultQuery());
        assertEquals(1, sellerInbox.size());
        MailImpl returnedMail = mapper.fromStoredMail(sellerInbox.getFirst());
        assertEquals(1, returnedMail.attachmentsInternal().size());
        CommonMessageAttachment returned = assertInstanceOf(
                CommonMessageAttachment.class, returnedMail.attachmentsInternal().getFirst());
        assertEquals(oversizedText, net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(returned.content().value()));
    }

    @Test
    void unsupportedPayoutFactoryFailsCodSendAndPayBeforeCharging() {
        java.util.concurrent.atomic.AtomicInteger withdrawCalls = new java.util.concurrent.atomic.AtomicInteger();
        MailServiceImpl.EconomyOperations trackingOps = new MailServiceImpl.EconomyOperations() {
            @Override public boolean has(UUID p, double a) { return true; }
            @Override public boolean withdraw(UUID p, double a) { withdrawCalls.incrementAndGet(); return true; }
            @Override public boolean deposit(UUID p, double a) { return true; }
            @Override public String format(double a) { return String.format("$%.2f", a); }
        };
        MailServiceImpl unsupportedService = new MailServiceImpl(
                database,
                mapper,
                executor,
                () -> config,
                vaultEnabled::get,
                firedEvents::add,
                playerRuntime,
                Messages::new,
                trackingOps,
                MailServiceImpl.PayoutAttachmentFactory.unsupported(),
                _ -> {});

        // 1. sendFromPlayer with COD fails fast before charging
        CommonMessageAttachment att = new CommonMessageAttachment(
                UUID.randomUUID(), "Note", false, AttachmentIcon.defaultIcon(), LocalDateTime.now(), null, Component.text("Hi"));
        CompletionException sendEx = assertThrows(CompletionException.class, () -> unsupportedService.sendFromPlayer(
                sellerPlayer.getUniqueId(), buyerUser, "COD", "body", List.of(att), 100.0).join());
        MailException sendCause = assertInstanceOf(MailException.class, sendEx.getCause());
        assertEquals(MailException.ErrorCode.COD_DISABLED, sendCause.errorCode());
        assertEquals(0, withdrawCalls.get());

        // 2. payCod on an existing player-sent pending COD mail fails fast before charging buyer
        MailImpl pendingCod = new MailImpl(
                UUID.randomUUID(),
                sellerUser,
                buyerUser,
                "Pending COD",
                "body",
                List.of(att),
                false,
                LocalDateTime.now(),
                100.0,
                CodStatus.PENDING,
                LocalDateTime.now().plusHours(24),
                null);
        database.createMail(mapper.toStoredMail(pendingCod));

        CompletionException payEx = assertThrows(CompletionException.class, () -> unsupportedService.payCod(
                buyerPlayer.getUniqueId(), pendingCod.id()).join());
        MailException payCause = assertInstanceOf(MailException.class, payEx.getCause());
        assertEquals(MailException.ErrorCode.COD_DISABLED, payCause.errorCode());
        assertEquals(0, withdrawCalls.get());
        StoredMail unchanged = database.getMail(pendingCod.id()).orElseThrow();
        assertEquals(CodStatus.PENDING, unchanged.codStatus());
    }

    @Test
    void sendFromPlayerReChecksPermissionsInsideSyncBlockBeforeConsuming() {
        java.util.concurrent.atomic.AtomicBoolean consumed = new java.util.concurrent.atomic.AtomicBoolean();
        CommonMessageAttachment trackingAtt = new CommonMessageAttachment(
                UUID.randomUUID(), "Note", false, AttachmentIcon.defaultIcon(), LocalDateTime.now(), null, Component.text("Hi")) {
            @Override
            public boolean consumeRequirement(UUID playerId) {
                consumed.set(true);
                return true;
            }
        };

        // Revoke send permission right before the player-sync closure executes
        mailService.setPlayerSyncScheduler((playerId, task, retired) -> {
            when(sellerPlayer.permissionValue(anyString())).thenReturn(TriState.FALSE);
            task.run();
            return true;
        });

        CompletionException ex = assertThrows(CompletionException.class, () -> mailService.sendFromPlayer(
                sellerPlayer.getUniqueId(), buyerUser, "Hello", "body", List.of(trackingAtt)).join());
        MailException cause = assertInstanceOf(MailException.class, ex.getCause());
        assertEquals(MailException.ErrorCode.PERMISSION_DENIED, cause.errorCode());
        assertFalse(consumed.get(), "Attachment requirement must not be consumed after permission revocation");
    }

    @Test
    void sendFromPlayerRejectsUnpinnableCurrencyAttachmentBeforeWithdrawing() {
        CurrencyId goldId = CurrencyId.parse("vault:gold");
        java.util.concurrent.atomic.AtomicInteger withdrawCalls = new java.util.concurrent.atomic.AtomicInteger();
        EconomyProvider provider = new EconomyProvider() {
            @Override public String namespace() { return "vault"; }
            @Override public boolean isAvailable() { return true; }
            @Override public String defaultCurrency() { return "gold"; }
            @Override public java.util.Set<String> currencies() { return java.util.Set.of("gold"); }
            @Override public String currencyNamePlural(String c) { return "Gold"; }
            @Override public String format(BigDecimal a, String c) { return a + " Gold"; }
            @Override public boolean has(UUID p, BigDecimal a, String c) { return true; }
            @Override public boolean withdraw(UUID p, BigDecimal a, String c) { withdrawCalls.incrementAndGet(); return true; }
            @Override public boolean deposit(UUID p, BigDecimal a, String c) { return true; }
        };
        ResolvedCurrency resolvedGold = new ResolvedCurrency(provider, goldId);
        MailServiceImpl.EconomyOperations ops = new MailServiceImpl.EconomyOperations() {
            @Override public @Nullable ResolvedCurrency capturePrimaryCurrency() { return resolvedGold; }
            @Override public Optional<ResolvedCurrency> resolveCurrency(@Nullable CurrencyId id) { return Optional.of(resolvedGold); }
            @Override public boolean has(UUID p, double a) { return true; }
            @Override public boolean withdraw(UUID p, double a) { withdrawCalls.incrementAndGet(); return true; }
            @Override public boolean deposit(UUID p, double a) { return true; }
            @Override public String format(double a) { return a + " Gold"; }
        };
        MailServiceImpl service = new MailServiceImpl(
                database, mapper, executor, () -> config, vaultEnabled::get,
                firedEvents::add, playerRuntime, Messages::new, ops,
                (amount, expireDuration) -> new CommonCurrencyAttachment(
                        amount + " Gold", false, AttachmentIcon.defaultIcon(), null, expireDuration, BigDecimal.valueOf(amount), goldId),
                _ -> {});

        // A CommonAttachment that uses default withCurrency() returning this (currency remains null)
        net.sabafly.mailbox.common.mail.CommonAttachment<net.sabafly.mailbox.api.attachment.CurrencyContent> unpinnable =
                new net.sabafly.mailbox.common.mail.CommonAttachment<>() {
                    private final UUID id = UUID.randomUUID();
                    @Override public UUID getId() { return id; }
                    @Override public AttachmentType getType() { return AttachmentType.CURRENCY; }
                    @Override public Component getName() { return Component.text("Unpinnable"); }
                    @Override public String getPlainName() { return "Unpinnable"; }
                    @Override public boolean opened() { return false; }
                    @Override public void setOpened(boolean opened) {}
                    @Override public @Nullable LocalDateTime getReceivedTime() { return null; }
                    @Override public void setReceivedTime(LocalDateTime receivedTime) {}
                    @Override public boolean isTemplate() { return false; }
                    @Override public boolean isExpired() { return false; }
                    @Override public @Nullable Duration expireDuration() { return null; }
                    @Override public void setExpireDuration(@Nullable Duration expireDuration) {}
                    @Override public net.sabafly.mailbox.common.mail.CommonAttachment<net.sabafly.mailbox.api.attachment.CurrencyContent> create(boolean opened) { return this; }
                    @Override public net.sabafly.mailbox.common.mail.CommonAttachment<net.sabafly.mailbox.api.attachment.CurrencyContent> createTemplateCopy() { return this; }
                    @Override public boolean checkRequirement(UUID playerId) { return true; }
                    @Override public boolean consumeRequirement(UUID playerId) { return true; }
                    @Override public void apply(UUID playerId) {}
                    @Override public net.sabafly.mailbox.api.attachment.CurrencyContent content() {
                        return new net.sabafly.mailbox.api.attachment.CurrencyContent(BigDecimal.TEN, null);
                    }
                    @Override public net.sabafly.mailbox.api.attachment.MailItem icon() { return Mockito.mock(net.sabafly.mailbox.api.attachment.MailItem.class); }
                    @Override public Component format() { return Component.text("10"); }
                };

        CompletionException ex = assertThrows(CompletionException.class, () -> service.sendFromPlayer(
                sellerPlayer.getUniqueId(), buyerUser, "Gold", "body", List.of(unpinnable)).join());
        MailException cause = assertInstanceOf(MailException.class, ex.getCause());
        assertEquals(MailException.ErrorCode.MISSING_REQUIREMENTS, cause.errorCode());
        assertEquals(0, withdrawCalls.get(), "Must not withdraw funds when currency attachment cannot pin resolved CurrencyId");
    }

    @Test
    void playerActorLabelMatchesPaperActorLabelFormat() {
        assertEquals(
                net.sabafly.mailbox.paper.service.PaperPlayerRuntime.actorLabel(sellerPlayer),
                mailService.playerActorLabel(sellerPlayer.getUniqueId()));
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
