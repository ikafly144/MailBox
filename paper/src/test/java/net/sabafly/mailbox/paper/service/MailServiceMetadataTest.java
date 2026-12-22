package net.sabafly.mailbox.paper.service;

import net.sabafly.mailbox.common.service.MailServiceImpl;
import net.sabafly.mailbox.common.service.TemplateServiceImpl;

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
import net.sabafly.mailbox.common.mail.MailImpl;
import net.sabafly.mailbox.common.mail.MailTemplateImpl;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import net.sabafly.mailbox.common.mail.attachments.CommonCommandAttachment;
import net.sabafly.mailbox.paper.mail.attachments.ItemAttachment;
import net.sabafly.mailbox.api.event.MailMetadataUpdateEvent;
import net.sabafly.mailbox.api.event.MailSendEvent;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.Mail;
import net.sabafly.mailbox.api.model.MailDraft;
import net.sabafly.mailbox.api.model.MailMetadata;
import net.sabafly.mailbox.api.model.MailMetadataKeys;
import net.sabafly.mailbox.api.model.MailTemplate;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.MailSort;
import net.sabafly.mailbox.api.query.MetadataFilter;
import net.sabafly.mailbox.api.query.Page;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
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

class MailServiceMetadataTest {

    private TestH2 database;
    private StorageMapper mapper;
    private AsyncExecutor executor;
    private Config config;
    private AtomicBoolean vaultEnabled;
    private Map<UUID, Double> balances;
    private List<MailBoxEvent> firedEvents;
    private TestPlayerRuntime playerRuntime;
    private MailServiceImpl mailService;
    private TemplateServiceImpl templateService;

    private ItemStack dummyIcon;
    private Player sellerPlayer;
    private Player buyerPlayer;
    private PlayerMailUser sellerUser;
    private PlayerMailUser buyerUser;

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
        database = new TestH2("jdbc:h2:mem:meta_test_" + UUID.randomUUID() + ";mode=MySQL;DB_CLOSE_DELAY=-1");
        database.initialize().join();
        executor = new AsyncExecutor("Meta-Test-Worker", 2);
        config = new Config();
        vaultEnabled = new AtomicBoolean(true);
        balances = new ConcurrentHashMap<>();
        firedEvents = new ArrayList<>();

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
                firedEvents::add,
                playerRuntime,
                Messages::new,
                economyOps,
                payoutFactory,
                _ -> {});
        templateService = new TemplateServiceImpl(database, mapper, executor, mailService, () -> config, () -> true, _ -> {});

        sellerPlayer = createMockPlayer(UUID.randomUUID(), "seller", "world_nether");
        buyerPlayer = createMockPlayer(UUID.randomUUID(), "buyer", null);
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

    private Player createMockPlayer(UUID id, String name, @Nullable String worldName) {
        Player player = Mockito.mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn(name);
        when(player.hasPermission("mailbox.cod.send")).thenReturn(true);
        when(player.hasPermission("mailbox.cod.fee.bypass")).thenReturn(false);
        when(player.hasPermission("mailbox.mailto.namespace.minecraft")).thenReturn(true);
        when(player.permissionValue("mailbox.mailto.namespace.minecraft")).thenReturn(TriState.TRUE);
        when(player.permissionValue(ArgumentMatchers.startsWith("mailbox.mailto.user."))).thenReturn(TriState.NOT_SET);
        if (worldName != null) {
            World world = Mockito.mock(World.class);
            when(world.getName()).thenReturn(worldName);
            when(player.getWorld()).thenReturn(world);
        }
        doAnswer(_ -> null).when(player).give(any(ItemStack.class));
        return playerRuntime.register(player);
    }

    private CommonCommandAttachment sampleCommandAttachment(String name) {
        return new CommonCommandAttachment(UUID.randomUUID(), name, false, AttachmentIcon.defaultIcon(), LocalDateTime.now(), Duration.ofDays(7),
                "say " + name);
    }

    private ItemAttachment sampleItemAttachment(String name) {
        return new ItemAttachment(UUID.randomUUID(), name, false, AttachmentIcon.defaultIcon(), LocalDateTime.now(), Duration.ofDays(7),
                dummyIcon);
    }

    @Test
    void apiSendPlayerSendAndReplyAttachBuiltInAndCustomMetadata() {
        Key customKey = new NamespacedKey("questplugin", "quest_id");
        MailDraft apiDraft = MailDraft.builder()
                .sender(sellerUser)
                .receiver(buyerUser)
                .subject("Quest Reward")
                .content("Well done")
                .putMetadata(customKey, "dragon_slay")
                .putMetadata(Key.key("questplugin", "stage"), 3)
                .build();

        Mail apiMail = mailService.send(apiDraft).join();
        assertEquals("dragon_slay", apiMail.metadata().getString(customKey).orElseThrow());
        assertEquals(3, apiMail.metadata().getInt(Key.key("questplugin", "stage")).orElseThrow());
        assertEquals(MailMetadataKeys.SOURCE_API, apiMail.metadata().getString(MailMetadataKeys.SOURCE).orElseThrow());

        MailSendEvent sendEvent = firedEvents.stream()
                .filter(MailSendEvent.class::isInstance)
                .map(MailSendEvent.class::cast)
                .findFirst()
                .orElseThrow();
        assertEquals(MailMetadataKeys.SOURCE_API, sendEvent.metadata().getString(MailMetadataKeys.SOURCE).orElseThrow());
        assertEquals("dragon_slay", sendEvent.metadata().getString(customKey).orElseThrow());

        // Player reply send with fee & world
        config.mail.mailPrice = 10;
        config.mail.attachmentPrice = 5;
        Mail replyMail = mailService.sendFromPlayer(
                sellerPlayer.getUniqueId(),
                buyerUser,
                "Re: Quest Reward",
                "Thanks!",
                List.of(sampleCommandAttachment("RewardTicket")),
                0.0,
                apiMail.id()).join();

        assertEquals(MailMetadataKeys.SOURCE_PLAYER,
                replyMail.metadata().getString(MailMetadataKeys.SOURCE).orElseThrow());
        assertEquals(15.0, replyMail.metadata().getDouble(MailMetadataKeys.SEND_FEE).orElseThrow(), 0.001);
        assertEquals("world_nether", replyMail.metadata().getString(MailMetadataKeys.SENDER_WORLD).orElseThrow());
        assertEquals(apiMail.id(), replyMail.metadata().getUuid(MailMetadataKeys.REPLY_TO).orElseThrow());

        // Player with null world omits SENDER_WORLD safely
        Mail noWorldMail = mailService.sendFromPlayer(
                buyerPlayer.getUniqueId(), sellerUser, "Hi", "From null world", List.of()).join();
        assertFalse(noWorldMail.metadata().containsKey(MailMetadataKeys.SENDER_WORLD));
        assertFalse(noWorldMail.metadata().containsKey(MailMetadataKeys.REPLY_TO));
        assertEquals(MailMetadataKeys.SOURCE_PLAYER,
                noWorldMail.metadata().getString(MailMetadataKeys.SOURCE).orElseThrow());
    }

    @Test
    void templatesPropagateMetadataOnManualAndAutoSend() {
        Key eventKey = Key.key("events", "campaign");
        MailTemplate created = templateService.create(builder -> builder
                .subject("Spring Festival")
                .content("Happy festival")
                .putMetadata(eventKey, "spring_2026")
                .putMetadata(Key.key("events", "bonus"), true)).join();

        assertEquals("spring_2026", created.metadata().getString(eventKey).orElseThrow());

        Mail sent = templateService.sendTemplate(created.id(), buyerUser).join();
        assertEquals("spring_2026", sent.metadata().getString(eventKey).orElseThrow());
        assertTrue(sent.metadata().getBoolean(Key.key("events", "bonus")).orElseThrow());
        assertEquals(MailMetadataKeys.SOURCE_TEMPLATE,
                sent.metadata().getString(MailMetadataKeys.SOURCE).orElseThrow());
        assertEquals(created.id(), sent.metadata().getUuid(MailMetadataKeys.TEMPLATE_ID).orElseThrow());
        assertFalse(sent.metadata().containsKey(MailMetadataKeys.TEMPLATE_INTERVAL));

        // Auto-send records template_auto and interval count
        MailTemplateImpl impl = mapper.fromStoredTemplate(database.getMailTemplate(created.id()).orElseThrow());
        MailImpl autoMail = impl.createAutoSendMail(sellerUser, 7L);
        database.createMail(mapper.toStoredMail(autoMail));

        Mail loadedAuto = mailService.findById(autoMail.id()).join().orElseThrow();
        assertEquals("spring_2026", loadedAuto.metadata().getString(eventKey).orElseThrow());
        assertEquals(MailMetadataKeys.SOURCE_TEMPLATE_AUTO,
                loadedAuto.metadata().getString(MailMetadataKeys.SOURCE).orElseThrow());
        assertEquals(created.id(), loadedAuto.metadata().getUuid(MailMetadataKeys.TEMPLATE_ID).orElseThrow());
        assertEquals(7L, loadedAuto.metadata().getLong(MailMetadataKeys.TEMPLATE_INTERVAL).orElseThrow());

        // TemplateService.update rejects reserved mailbox namespace
        MailTemplate spoofedTemplate = new MailTemplateImpl(
                impl.id(), impl.subject(), impl.content(), impl.attachmentsInternal(),
                impl.autoSend(), impl.sender(), impl.startTime(), impl.endTime(),
                impl.interval(), impl.permission(), impl.codPrice(),
                MailMetadata.of(MailMetadataKeys.SOURCE, "spoofed"));
        assertThrows(IllegalArgumentException.class, () -> templateService.update(spoofedTemplate));
    }

    @Test
    void codPayoutAndReturnMailsRecordRelatedMailMetadataWithoutCopyingCustomKeys() {
        config.cod.enabled = true;
        config.cod.minPrice = 10.0;
        config.cod.taxRate = 10.0;

        Key marketKey = Key.key("market", "listing_id");

        // 1. Paid COD -> payout mail metadata
        Mail codPaidOriginal = mailService.send(MailDraft.builder()
                .sender(sellerUser)
                .receiver(buyerUser)
                .subject("Diamond Sword")
                .content("Pay 200")
                .addAttachment(sampleItemAttachment("Sword"))
                .codPrice(200.0)
                .putMetadata(marketKey, "LST-1")
                .build()).join();

        mailService.payCod(buyerPlayer.getUniqueId(), codPaidOriginal.id()).join();

        Page<Mail> payoutResults = mailService.findByMetadata(
                MailMetadataKeys.RELATED_MAIL_ID, codPaidOriginal.id().toString()).join();
        assertEquals(1, payoutResults.items().size());
        Mail payoutMail = payoutResults.items().getFirst();
        assertEquals(sellerUser.id(), payoutMail.receiver().id());
        assertEquals(MailMetadataKeys.SOURCE_COD_PAYOUT,
                payoutMail.metadata().getString(MailMetadataKeys.SOURCE).orElseThrow());
        assertEquals(codPaidOriginal.id(),
                payoutMail.metadata().getUuid(MailMetadataKeys.RELATED_MAIL_ID).orElseThrow());
        assertEquals(buyerPlayer.getUniqueId(),
                payoutMail.metadata().getUuid(MailMetadataKeys.COD_BUYER_ID).orElseThrow());
        assertEquals(200.0, payoutMail.metadata().getDouble(MailMetadataKeys.COD_GROSS_AMOUNT).orElseThrow(), 0.001);
        assertEquals(20.0, payoutMail.metadata().getDouble(MailMetadataKeys.COD_TAX_AMOUNT).orElseThrow(), 0.001);
        assertEquals(180.0, payoutMail.metadata().getDouble(MailMetadataKeys.COD_NET_AMOUNT).orElseThrow(), 0.001);
        assertFalse(payoutMail.metadata().containsKey(marketKey));

        // 2. Rejected COD -> return mail metadata
        Mail codRejectOriginal = mailService.send(MailDraft.builder()
                .sender(sellerUser)
                .receiver(buyerUser)
                .subject("Rejected Axe")
                .content("Pay 100")
                .addAttachment(sampleItemAttachment("Axe"))
                .codPrice(100.0)
                .putMetadata(marketKey, "LST-2")
                .build()).join();

        mailService.rejectCod(buyerPlayer.getUniqueId(), codRejectOriginal.id()).join();

        Mail rejectReturn = mailService.findByMetadata(
                MailMetadataKeys.RELATED_MAIL_ID, codRejectOriginal.id().toString()).join().items().getFirst();
        assertEquals(MailMetadataKeys.SOURCE_COD_RETURN,
                rejectReturn.metadata().getString(MailMetadataKeys.SOURCE).orElseThrow());
        assertEquals(MailMetadataKeys.COD_RETURN_REASON_REJECTED,
                rejectReturn.metadata().getString(MailMetadataKeys.COD_RETURN_REASON).orElseThrow());
        assertFalse(rejectReturn.metadata().containsKey(marketKey));

        // 3. Expired COD -> return mail metadata
        Mail codExpireOriginal = mailService.send(MailDraft.builder()
                .sender(sellerUser)
                .receiver(buyerUser)
                .subject("Expired Bow")
                .content("Pay 100")
                .addAttachment(sampleItemAttachment("Bow"))
                .codPrice(100.0)
                .codExpireDuration(Duration.ofSeconds(1))
                .build()).join();
        // Force expiration timestamp into the past directly via H2 SQL
        try (var conn = database.getConnection();
                var ps = conn.prepareStatement("UPDATE mailbox_mails SET cod_expires_at = ? WHERE id = ?")) {
            ps.setTimestamp(1, java.sql.Timestamp.valueOf(LocalDateTime.now().minusMinutes(5)));
            ps.setString(2, codExpireOriginal.id().toString());
            ps.executeUpdate();
        } catch (Exception e) {
            fail(e);
        }

        assertEquals(1, mailService.processExpiredCodMails());
        Mail expireReturn = mailService.findByMetadata(
                MailMetadataKeys.RELATED_MAIL_ID, codExpireOriginal.id().toString()).join().items().getFirst();
        assertEquals(MailMetadataKeys.SOURCE_COD_RETURN,
                expireReturn.metadata().getString(MailMetadataKeys.SOURCE).orElseThrow());
        assertEquals(MailMetadataKeys.COD_RETURN_REASON_EXPIRED,
                expireReturn.metadata().getString(MailMetadataKeys.COD_RETURN_REASON).orElseThrow());
    }

    @Test
    void postSendMetadataMutationsUpdatePersistFireEventsAndProtectMailboxNamespace() {
        Key k1 = Key.key("shop", "status");
        Key k2 = Key.key("shop", "note");

        Mail mail1 = mailService.send(MailDraft.builder()
                .sender(sellerUser)
                .receiver(buyerUser)
                .subject("M1")
                .putMetadata(k1, "pending")
                .build()).join();
        Mail mail2 = mailService.send(MailDraft.builder()
                .sender(buyerUser)
                .receiver(sellerUser)
                .subject("M2")
                .putMetadata(k1, "pending")
                .build()).join();

        // Cross-inbox lookup
        assertEquals(2L, mailService.findByMetadata(k1, "pending").join().totalItems());

        // setMetadata
        Mail afterSet = mailService.setMetadata(mail1.id(), k2, "reviewed").join();
        assertEquals("reviewed", afterSet.metadata().getString(k2).orElseThrow());
        assertTrue(firedEvents.stream().anyMatch(e -> e instanceof MailMetadataUpdateEvent u
                && u.mail().id().equals(mail1.id())
                && u.newMetadata().matches(k2, "reviewed")));

        // updateMetadata using removeNamespace preserves mailbox:*
        Mail afterUpdate = mailService.updateMetadata(mail1.id(), b -> b
                .removeNamespace("shop")
                .put(k1, "completed")).join();
        assertEquals("completed", afterUpdate.metadata().getString(k1).orElseThrow());
        assertFalse(afterUpdate.metadata().containsKey(k2));
        assertEquals(MailMetadataKeys.SOURCE_API,
                afterUpdate.metadata().getString(MailMetadataKeys.SOURCE).orElseThrow());

        // removeMetadata
        Mail afterRemove = mailService.removeMetadata(mail1.id(), k1).join();
        assertFalse(afterRemove.metadata().containsKey(k1));
        assertEquals(1L, mailService.findByMetadata(
                List.of(MetadataFilter.hasKey(k1)), MailSort.NEWEST_FIRST, 1, 10).join().totalItems());

        // Unknown mail throws MAIL_NOT_FOUND
        CompletionException ce = assertThrows(CompletionException.class,
                () -> mailService.setMetadata(UUID.randomUUID(), k1, "x").join());
        assertInstanceOf(MailException.class, ce.getCause());
        assertEquals(MailException.ErrorCode.MAIL_NOT_FOUND, ((MailException) ce.getCause()).errorCode());

        // Empty filter collection rejected
        assertThrows(IllegalArgumentException.class,
                () -> mailService.findByMetadata(List.of(), MailSort.NEWEST_FIRST, 1, 10));

        // Reserved namespace tampering rejected across all mutation methods
        assertThrows(IllegalArgumentException.class,
                () -> mailService.setMetadata(mail2.id(), MailMetadataKeys.SOURCE, "spoofed"));
        assertThrows(IllegalArgumentException.class,
                () -> mailService.removeMetadata(mail2.id(), MailMetadataKeys.SOURCE));

        CompletionException clearErr = assertThrows(CompletionException.class,
                () -> mailService.updateMetadata(mail2.id(), MailMetadata.Builder::clear).join());
        assertInstanceOf(IllegalArgumentException.class, clearErr.getCause());

        CompletionException spoofErr = assertThrows(CompletionException.class,
                () -> mailService.updateMetadata(mail2.id(), b -> b.put(MailMetadataKeys.SOURCE, "spoofed")).join());
        assertInstanceOf(IllegalArgumentException.class, spoofErr.getCause());

        // Verify mail2 metadata remained untouched
        Mail reloadedMail2 = mailService.findById(mail2.id()).join().orElseThrow();
        assertEquals(MailMetadataKeys.SOURCE_API,
                reloadedMail2.metadata().getString(MailMetadataKeys.SOURCE).orElseThrow());
        assertEquals("pending", reloadedMail2.metadata().getString(k1).orElseThrow());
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
