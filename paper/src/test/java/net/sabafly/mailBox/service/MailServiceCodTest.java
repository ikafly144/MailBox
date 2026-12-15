package net.sabafly.mailBox.service;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.util.TriState;
import net.sabafly.mailBox.configuration.Config;
import net.sabafly.mailBox.configuration.Messages;
import net.sabafly.mailBox.database.ItemCodec;
import net.sabafly.mailBox.database.impl.H2;
import net.sabafly.mailBox.mail.IAttachment;
import net.sabafly.mailBox.mail.MailImpl;
import net.sabafly.mailBox.mail.PlayerMailUser;
import net.sabafly.mailBox.mail.SystemMailUser;
import net.sabafly.mailBox.mail.attachments.CommandAttachment;
import net.sabafly.mailBox.mail.attachments.ItemAttachment;
import net.sabafly.mailBox.mail.attachments.CurrencyAttachment;
import net.sabafly.mailbox.api.event.MailCodExpireEvent;
import net.sabafly.mailbox.api.event.MailCodPayEvent;
import net.sabafly.mailbox.api.event.MailCodRejectEvent;
import net.sabafly.mailbox.api.event.MailSendEvent;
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
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

class MailServiceCodTest {

    private TestH2 database;
    private AsyncExecutor executor;
    private Config config;
    private AtomicBoolean vaultEnabled;
    private Map<UUID, Double> balances;
    private List<MailBoxEvent> firedEvents;
    private Consumer<MailBoxEvent> customEventHook;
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
        dummyIcon = Mockito.mock(ItemStack.class);
        when(dummyIcon.clone()).thenReturn(dummyIcon);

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

        database = new TestH2("jdbc:h2:mem:cod_test_" + UUID.randomUUID() + ";mode=MySQL;DB_CLOSE_DELAY=-1", stubCodec);
        database.setup();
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
            public boolean has(Player player, double amount) {
                return balances.getOrDefault(player.getUniqueId(), 0.0) >= amount;
            }

            @Override
            public boolean withdraw(Player player, double amount) {
                double current = balances.getOrDefault(player.getUniqueId(), 0.0);
                if (current < amount) {
                    return false;
                }
                balances.put(player.getUniqueId(), current - amount);
                return true;
            }

            @Override
            public boolean deposit(Player player, double amount) {
                balances.merge(player.getUniqueId(), amount, Double::sum);
                return true;
            }

            @Override
            public String format(double amount) {
                return String.format("$%.2f", amount);
            }
        };

        MailServiceImpl.PayoutAttachmentFactory payoutFactory = (amount, expireDuration) -> new CommandAttachment(
                "PAYOUT:" + amount, false, dummyIcon, LocalDateTime.now(), expireDuration, "payout " + amount);

        mailService = new MailServiceImpl(
                database,
                executor,
                () -> config,
                vaultEnabled::get,
                event -> {
                    firedEvents.add(event);
                    customEventHook.accept(event);
                },
                (_, task) -> task.run(),
                Messages::new,
                economyOps,
                payoutFactory);
        templateService = new TemplateServiceImpl(database, executor, mailService);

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
        database.close();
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
        doAnswer(inv -> {
            ItemStack item = inv.getArgument(0);
            givenItems.add(item);
            return null;
        }).when(player).give(any(ItemStack.class));
        return player;
    }

    private CommandAttachment sampleCommandAttachment(String label) {
        return new CommandAttachment(UUID.randomUUID(), label, false, dummyIcon, null, Duration.ofDays(7),
                "say " + label);
    }

    private ItemAttachment sampleItemAttachment(String name) {
        return new ItemAttachment(UUID.randomUUID(), name, false, dummyIcon, LocalDateTime.now(), Duration.ofDays(7),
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
                .sendFromPlayer(sellerPlayer, buyerUser, "Sword", "Buy", List.of(sampleCommandAttachment("S")), 100.0)
                .join());
        config.cod.enabled = true;

        // Missing permission
        when(sellerPlayer.hasPermission("mailbox.cod.send")).thenReturn(false);
        assertThrowsMailException(MailException.ErrorCode.PERMISSION_DENIED, () -> mailService
                .sendFromPlayer(sellerPlayer, buyerUser, "Sword", "Buy", List.of(sampleCommandAttachment("S")), 100.0)
                .join());
        when(sellerPlayer.hasPermission("mailbox.cod.send")).thenReturn(true);

        // Out of range
        assertThrowsMailException(MailException.ErrorCode.COD_INVALID_AMOUNT, () -> mailService
                .sendFromPlayer(sellerPlayer, buyerUser, "Sword", "Buy", List.of(sampleCommandAttachment("S")), 5.0)
                .join());
        assertThrowsMailException(MailException.ErrorCode.COD_INVALID_AMOUNT, () -> mailService
                .sendFromPlayer(sellerPlayer, buyerUser, "Sword", "Buy", List.of(sampleCommandAttachment("S")), 600.0)
                .join());

        // Empty attachments forbidden
        assertThrowsMailException(MailException.ErrorCode.MISSING_REQUIREMENTS,
                () -> mailService.sendFromPlayer(sellerPlayer, buyerUser, "Empty", "Buy", List.of(), 100.0).join());

        // Vault attachment forbidden
        CurrencyAttachment vaultAtt = new CurrencyAttachment("50", false, dummyIcon, null, Duration.ofDays(7),
                new BigDecimal("50.0"));
        assertThrowsMailException(MailException.ErrorCode.COD_INVALID_AMOUNT, () -> mailService
                .sendFromPlayer(sellerPlayer, buyerUser, "Cash", "Buy", List.of(vaultAtt), 100.0).join());

        // Cancelled MailSendEvent refunds sendFee
        customEventHook = event -> {
            if (event instanceof MailSendEvent mse) {
                mse.setCancelled(true);
            }
        };
        assertThrowsMailException(MailException.ErrorCode.CANCELLED, () -> mailService.sendFromPlayer(sellerPlayer,
                buyerUser, "Cancelled", "Buy", List.of(sampleCommandAttachment("S")), 100.0).join());
        assertEquals(1000.0, balances.get(sellerPlayer.getUniqueId()), 0.001);
        customEventHook = _ -> {
        };

        // Successful send deducts sendFee
        Mail sent = mailService
                .sendFromPlayer(sellerPlayer, buyerUser, "Diamond", "Buy", List.of(sampleCommandAttachment("D")), 100.0)
                .join();
        assertEquals(CodStatus.PENDING, sent.codStatus());
        assertEquals(100.0, sent.codPrice(), 0.001);
        assertNotNull(sent.codExpiresAt());
        assertEquals(975.0, balances.get(sellerPlayer.getUniqueId()), 0.001);

        // Bypass fee permission waives sendFee
        when(sellerPlayer.hasPermission("mailbox.cod.fee.bypass")).thenReturn(true);
        mailService.sendFromPlayer(sellerPlayer, buyerUser, "Diamond2", "Buy", List.of(sampleCommandAttachment("D2")),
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
        database.createMail(codMail);

        // Before paying, claiming is blocked
        assertThrowsMailException(MailException.ErrorCode.COD_PAYMENT_REQUIRED, () -> mailService
                .claimAttachment(buyerPlayer, codMail.id(), codMail.attachments().getFirst().id()).join());

        Mail paid = mailService.payCod(buyerPlayer, codMail.id()).join();
        assertEquals(CodStatus.PAID, paid.codStatus());
        assertNotNull(paid.codPaidAt());
        assertEquals(800.0, balances.get(buyerPlayer.getUniqueId()), 0.001);

        // Seller receives payout mail (200 - 10% tax = 180)
        List<MailImpl> sellerMails = database.queryMails(sellerUser, MailQuery.defaultQuery());
        assertEquals(1, sellerMails.size());
        MailImpl payoutMail = sellerMails.getFirst();
        assertEquals(SystemMailUser.SYSTEM_USER.id(), payoutMail.sender().id());
        assertEquals(1, payoutMail.attachments().size());
        assertTrue(payoutMail.attachments().getFirst().name().contains("180"));
        assertTrue(firedEvents.stream().anyMatch(MailCodPayEvent.class::isInstance));

        // Buyer can now claim the unlocked item attachment
        Boolean claimed = mailService.claimAttachment(buyerPlayer, codMail.id(), paid.attachments().getFirst().id())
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
                () -> mailService.payCod(sellerPlayer, codMail.id()).join());

        // Insufficient funds
        balances.put(buyerPlayer.getUniqueId(), 50.0);
        assertThrowsMailException(MailException.ErrorCode.INSUFFICIENT_FUNDS,
                () -> mailService.payCod(buyerPlayer, codMail.id()).join());
        balances.put(buyerPlayer.getUniqueId(), 1000.0);

        // Cancelled MailCodPayEvent leaves balance untouched
        customEventHook = event -> {
            if (event instanceof MailCodPayEvent payEvent) {
                payEvent.setCancelled(true);
            }
        };
        assertThrowsMailException(MailException.ErrorCode.CANCELLED,
                () -> mailService.payCod(buyerPlayer, codMail.id()).join());
        assertEquals(1000.0, balances.get(buyerPlayer.getUniqueId()), 0.001);

        // Concurrent state transition between withdrawal and CAS triggers automatic
        // refund
        customEventHook = event -> {
            if (event instanceof MailCodPayEvent) {
                database.transitionCodStatus(codMail.id(), CodStatus.PENDING, CodStatus.EXPIRED, null, null);
            }
        };
        assertThrowsMailException(MailException.ErrorCode.COD_STATE_INVALID,
                () -> mailService.payCod(buyerPlayer, codMail.id()).join());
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

        Mail rejected = mailService.rejectCod(buyerPlayer, codMail.id()).join();
        assertEquals(CodStatus.REJECTED, rejected.codStatus());
        assertTrue(firedEvents.stream().anyMatch(MailCodRejectEvent.class::isInstance));

        // Seller receives return mail with cloned attachment
        List<MailImpl> sellerInbox = database.queryMails(sellerUser, MailQuery.defaultQuery());
        assertEquals(1, sellerInbox.size());
        assertEquals(1, sellerInbox.getFirst().attachments().size());
        assertEquals(CodStatus.NONE, sellerInbox.getFirst().codStatus());

        // Claiming from rejected mail is forbidden, but deleting it is allowed
        assertThrowsMailException(MailException.ErrorCode.COD_STATE_INVALID, () -> mailService
                .claimAttachment(buyerPlayer, codMail.id(), codMail.attachments().getFirst().id()).join());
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
        database.createMail(overdue);
        database.createMail(active);

        int count = mailService.processExpiredCodMails();
        assertEquals(1, count);
        assertEquals(0, mailService.processExpiredCodMails());

        assertEquals(CodStatus.EXPIRED, database.getMail(overdue.id()).orElseThrow().codStatus());
        assertEquals(CodStatus.PENDING, database.getMail(active.id()).orElseThrow().codStatus());
        assertTrue(firedEvents.stream().anyMatch(MailCodExpireEvent.class::isInstance));

        List<MailImpl> sellerInbox = database.queryMails(sellerUser, MailQuery.defaultQuery());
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
                .claimAllAttachments(buyerPlayer, List.of(pendingCod.id(), normalWithItem.id())).join();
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

        mailService.payCod(buyerPlayer, delivered.id()).join();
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
                sellerPlayer,
                buyerUser,
                "Test Refund",
                "Body",
                List.of(),
                0.0,
                null).join());

        assertEquals(100.0, balances.get(sellerPlayer.getUniqueId()), 0.001);
    }

    private static final class TestH2 extends H2 {
        private final Map<UUID, MailUser> registered = new ConcurrentHashMap<>();

        private TestH2(String jdbcUrl, ItemCodec itemCodec) {
            super(jdbcUrl, itemCodec);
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
