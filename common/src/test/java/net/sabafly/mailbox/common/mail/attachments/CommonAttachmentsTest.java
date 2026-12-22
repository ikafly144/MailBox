package net.sabafly.mailbox.common.mail.attachments;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.attachment.Attachment;
import net.sabafly.mailbox.api.attachment.AttachmentContent;
import net.sabafly.mailbox.api.attachment.AttachmentIcon;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CurrencyContent;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.attachment.MailItem;
import net.sabafly.mailbox.api.attachment.NbtAttachmentContent;
import net.sabafly.mailbox.api.extension.AttachmentHandler;
import net.sabafly.mailbox.api.extension.EconomyProvider;
import net.sabafly.mailbox.api.storage.StoredAttachment;
import net.sabafly.mailbox.common.MailBox;
import net.sabafly.mailbox.common.configuration.ConfigLoader;
import net.sabafly.mailbox.common.mail.CommonAttachment;
import net.sabafly.mailbox.common.module.builtin.attachments.CommonBuiltinAttachmentsModule;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.common.service.PlayerRuntime;
import net.sabafly.mailbox.common.storage.CommonAttachmentCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

class CommonAttachmentsTest {

    @Test
    void attachmentIconAndMailItemOfKeyRoundTrip() {
        AttachmentIcon def = AttachmentIcon.defaultIcon();
        assertNull(def.toMailItem());

        Key diamond = Key.key("minecraft:diamond");
        AttachmentIcon itemIdIcon = AttachmentIcon.of(diamond);
        MailItem itemFromKey = itemIdIcon.toMailItem();
        assertNotNull(itemFromKey);
        assertEquals(diamond, itemFromKey.itemId().orElseThrow());
        assertEquals(1, itemFromKey.count());

        MailItem custom = MailItem.of(Key.key("minecraft:emerald"), 5);
        assertEquals(5, custom.count());
        AttachmentIcon customIcon = AttachmentIcon.of(custom);
        assertSame(custom, customIcon.toMailItem());
        assertEquals(AttachmentIcon.DEFAULT, AttachmentIcon.fromNullable(null));
        assertThrows(IllegalArgumentException.class, () -> MailItem.of(diamond, 0));
    }

    @Test
    void commonAttachmentCodecAndFactoryRoundTripMessageCommandCurrencyAndUnknown() {
        ModuleExtensions extensions = new ModuleExtensions();
        CommonBuiltinAttachmentsModule.registerDefaultHandlers(extensions);
        CommonAttachmentCodec codec = new CommonAttachmentCodec(
                extensions, () -> MailItem.of(Key.key("minecraft:paper")).toGzipBytes());
        CommonAttachmentFactory factory = new CommonAttachmentFactory();

        // 1. Message with Default icon preserves Default across save/reload (#6)
        Attachment<?> msgApi = new CommonMessageAttachment(
                "Greeting", false, AttachmentIcon.defaultIcon(),
                LocalDateTime.now(), Duration.ofDays(3), Component.text("Hello Common"));
        CommonAttachment<?> msg = codec.fromApi(msgApi);
        StoredAttachment storedMsg = codec.toStoredAttachment(msg);
        assertNotNull(storedMsg.previewItemBytes());
        assertEquals(0, storedMsg.previewItemBytes().length, "Default icon should be stored as empty bytes");
        CommonAttachment<?> loadedMsg = codec.fromStoredAttachment(storedMsg);
        assertInstanceOf(CommonMessageAttachment.class, loadedMsg);
        assertEquals(AttachmentIcon.defaultIcon(), loadedMsg.attachmentIcon());
        assertEquals("Greeting", loadedMsg.getPlainName());
        assertEquals(Duration.ofDays(3), loadedMsg.expireDuration());
        assertFalse(loadedMsg.isTemplate());
        assertTrue(loadedMsg.createTemplateCopy().isTemplate());
        assertTrue(loadedMsg.create(true).opened());

        // 2. Command
        Attachment<?> cmdApi = factory.command("give {player} diamond 1").name("Reward").build();
        CommonAttachment<?> cmd = codec.fromApi(cmdApi);
        CommonAttachment<?> loadedCmd = codec.fromStoredAttachment(codec.toStoredAttachment(cmd));
        assertInstanceOf(CommonCommandAttachment.class, loadedCmd);
        assertEquals("give {player} diamond 1", ((CommonCommandAttachment) loadedCmd).content().value());

        // 3. Currency + withCurrency pinning preserves custom name (#5)
        CurrencyId gold = CurrencyId.parse("vault:gold");
        Attachment<?> curApi = factory.currency(new BigDecimal("125.50"), null)
                .name("Quest Reward")
                .build();
        CommonAttachment<?> cur = codec.fromApi(curApi);
        assertEquals("Quest Reward", cur.getPlainName());
        CommonAttachment<?> pinned = cur.withCurrency(gold);
        assertInstanceOf(CommonCurrencyAttachment.class, pinned);
        assertEquals("Quest Reward", pinned.getPlainName());
        assertEquals(gold, ((CommonCurrencyAttachment) pinned).content().currency());
        CommonAttachment<?> loadedCur = codec.fromStoredAttachment(codec.toStoredAttachment(pinned));
        assertInstanceOf(CommonCurrencyAttachment.class, loadedCur);
        assertEquals("Quest Reward", loadedCur.getPlainName());
        assertEquals(new BigDecimal("125.50"), ((CommonCurrencyAttachment) loadedCur).content().amount());
        assertEquals(gold, ((CommonCurrencyAttachment) loadedCur).content().currency());

        // 4. Unknown (lossless NBT round-trip)
        AttachmentType customType = AttachmentType.of("thirdparty", "voucher");
        CompoundBinaryTag customTag = CompoundBinaryTag.builder().putString("code", "VIP-2026").build();
        Attachment<?> unkApi = factory.nbt(customType, customTag).name("VIP Voucher").build();
        CommonAttachment<?> unk = codec.fromApi(unkApi);
        assertTrue(unk.isUnknown());
        assertFalse(unk.canOpen());
        assertThrows(UnsupportedOperationException.class, () -> unk.apply(UUID.randomUUID()));
        CommonAttachment<?> loadedUnk = codec.fromStoredAttachment(codec.toStoredAttachment(unk));
        assertInstanceOf(CommonUnknownAttachment.class, loadedUnk);
        assertEquals("VIP-2026", loadedUnk.toNbt().getString("code"));
    }

    @Test
    void legacyCurrencyAndMessagePayloadsDecodeCleanlyIncludingCollisionEdgeCases() {
        // Legacy 8-byte double currency payload
        byte[] legacyDouble = ByteBuffer.allocate(8).putDouble(42.25).array();
        CommonCurrencyAttachment decodedDouble = CommonCurrencyAttachment.deserialize(
                UUID.randomUUID(), "Legacy Cash", false, legacyDouble,
                CommonCurrencyAttachment.DEFAULT_ICON, LocalDateTime.now(), null);
        assertEquals("Legacy Cash", decodedDouble.getPlainName());
        assertEquals(0, BigDecimal.valueOf(42.25).compareTo(decodedDouble.content().amount()));
        assertNull(decodedDouble.content().currency());

        // 8-byte legacy currency payload colliding with GZIP magic 0x1F 0x8B (#8)
        byte[] gzipCollidingDouble = ByteBuffer.allocate(8).putLong(0x1f8b000000000000L).array();
        double expectedGzipDouble = ByteBuffer.wrap(gzipCollidingDouble).getDouble();
        ModuleExtensions extensions = new ModuleExtensions();
        CommonBuiltinAttachmentsModule.registerDefaultHandlers(extensions);
        CommonAttachmentCodec codec = new CommonAttachmentCodec(
                extensions, () -> MailItem.of(Key.key("minecraft:paper")).toGzipBytes());
        CommonAttachment<?> decodedGzipCollision = codec.deserialize(
                AttachmentType.CURRENCY, UUID.randomUUID(), "Gzip Collision", false,
                gzipCollidingDouble, AttachmentIcon.defaultIcon(), LocalDateTime.now(), null);
        assertInstanceOf(CommonCurrencyAttachment.class, decodedGzipCollision);
        assertEquals(0, BigDecimal.valueOf(expectedGzipDouble)
                .compareTo(((CommonCurrencyAttachment) decodedGzipCollision).content().amount()));

        // Legacy double+currencyId payload colliding with V1_MAGIC ("MBC\1") (#9)
        byte[] currencyStrBytes = "vault:default".getBytes(StandardCharsets.UTF_8);
        ByteBuffer v1CollisionBuf = ByteBuffer.allocate(8 + 2 + currencyStrBytes.length);
        v1CollisionBuf.putLong(0x4d42430100000000L);
        v1CollisionBuf.putShort((short) currencyStrBytes.length);
        v1CollisionBuf.put(currencyStrBytes);
        double expectedV1CollisionDouble = Double.longBitsToDouble(0x4d42430100000000L);
        CurrencyContent decodedV1Collision = CommonCurrencyAttachment.decodePayload(v1CollisionBuf.array());
        assertEquals(0, BigDecimal.valueOf(expectedV1CollisionDouble).compareTo(decodedV1Collision.amount()));
        assertEquals(CurrencyId.parse("vault:default"), decodedV1Collision.currency());

        // V1 binary currency payload
        CurrencyId gems = CurrencyId.parse("vault:gems");
        byte[] v1 = CommonCurrencyAttachment.encodePayload(new BigDecimal("999.99"), gems);
        CommonCurrencyAttachment decodedV1 = CommonCurrencyAttachment.deserialize(
                UUID.randomUUID(), "999.99", false, v1,
                CommonCurrencyAttachment.DEFAULT_ICON, LocalDateTime.now(), null);
        assertEquals(new BigDecimal("999.99"), decodedV1.content().amount());
        assertEquals(gems, decodedV1.content().currency());

        // Legacy UTF-8 message payload
        byte[] legacyMsg = "Plain legacy text".getBytes(StandardCharsets.UTF_8);
        CommonMessageAttachment decodedMsg = CommonMessageAttachment.deserialize(
                UUID.randomUUID(), "Legacy", false, legacyMsg,
                CommonMessageAttachment.DEFAULT_ICON, LocalDateTime.now(), null);
        assertEquals(Component.text("Plain legacy text"), decodedMsg.content().value());
    }

    @Test
    void commonApiAttachmentAdapterPinsCurrencyPreservingExtraNbtAndDelegatesClaim() {
        AttachmentHandler handler = mock(AttachmentHandler.class);
        UUID playerId = UUID.randomUUID();
        CurrencyId gold = CurrencyId.parse("vault:gold");

        CompoundBinaryTag extraNbt = CompoundBinaryTag.builder()
                .putString("amount", "50")
                .putString("issuer", "guild-bank")
                .putInt("tier", 3)
                .build();

        Attachment<CurrencyContent> raw = new Attachment<>() {
            @Override public AttachmentType type() { return AttachmentType.CURRENCY; }
            @Override public String name() { return "50 Gold"; }
            @Override public Component displayName() { return Component.text("50 Gold"); }
            @Override public CurrencyContent content() { return new CurrencyContent(BigDecimal.valueOf(50), null); }
            @Override public MailItem icon() { return null; }
            @Override public Component format() { return Component.text("50 Gold"); }
            @Override public Duration expireDuration() { return null; }
            @Override public CompoundBinaryTag toNbt() { return extraNbt; }
        };

        CommonApiAttachmentAdapter<CurrencyContent> adapter = new CommonApiAttachmentAdapter<>(
                raw, handler, UUID.randomUUID(), "50 Gold", false,
                extraNbt, AttachmentIcon.defaultIcon(), LocalDateTime.now(), null);

        CommonApiAttachmentAdapter<CurrencyContent> pinned = adapter.withCurrency(gold);
        assertNotSame(adapter, pinned);
        assertEquals(gold, pinned.content().currency());
        assertEquals("vault:gold", pinned.toNbt().getString("currency"));
        // Third-party extra NBT fields must be preserved (#2)
        assertEquals("guild-bank", pinned.toNbt().getString("issuer"));
        assertEquals(3, pinned.toNbt().getInt("tier"));

        when(handler.claim(playerId, raw)).thenReturn(true);
        assertDoesNotThrow(() -> adapter.apply(playerId));
    }

    @Test
    void thirdPartyLegacyDeserializerAndConsistentUuidInCommonAttachmentCodec() {
        AttachmentType voucherType = AttachmentType.of("thirdparty", "voucher");
        AtomicReference<UUID> receivedNbtUuid = new AtomicReference<>();
        AtomicBoolean claimedLegacy = new AtomicBoolean(false);

        AttachmentHandler handler = new AttachmentHandler() {
            @Override
            public AttachmentType type() {
                return voucherType;
            }

            @Override
            public Attachment<?> deserializeNbt(
                    UUID id, String name, boolean received, CompoundBinaryTag payload,
                    MailItem icon, LocalDateTime receivedTime, Duration expireDuration) {
                receivedNbtUuid.set(id);
                return simpleVoucher(voucherType, name, payload);
            }

            @Override
            public Attachment<?> deserializeLegacy(
                    UUID id, String name, boolean received, byte[] rawPayload,
                    MailItem icon, LocalDateTime receivedTime, Duration expireDuration) {
                String code = new String(rawPayload, StandardCharsets.UTF_8);
                return simpleVoucher(voucherType, name,
                        CompoundBinaryTag.builder().putString("code", code).build());
            }

            @Override
            public boolean claim(UUID playerId, Attachment<?> attachment) {
                claimedLegacy.set(true);
                return true;
            }
        };

        ModuleExtensions extensions = new ModuleExtensions();
        extensions.registerAttachmentHandler(handler);
        CommonAttachmentCodec codec = new CommonAttachmentCodec(
                extensions, () -> MailItem.of(Key.key("minecraft:paper")).toGzipBytes());

        // #4: Non-GZIP legacy bytes delegate to registered third-party handler.deserializeLegacy
        byte[] rawLegacy = "LEGACY-CODE-99".getBytes(StandardCharsets.UTF_8);
        CommonAttachment<?> decodedLegacy = codec.deserialize(
                voucherType, UUID.randomUUID(), "Old Voucher", false,
                rawLegacy, AttachmentIcon.defaultIcon(), LocalDateTime.now(), null);
        assertFalse(decodedLegacy.isUnknown());
        assertEquals("LEGACY-CODE-99", decodedLegacy.toNbt().getString("code"));
        decodedLegacy.apply(UUID.randomUUID());
        assertTrue(claimedLegacy.get());

        // #7: convertApi passes the exact same UUID to handler.deserializeNbt and adapter
        Attachment<?> rawApi = simpleVoucher(voucherType, "Fresh Voucher",
                CompoundBinaryTag.builder().putString("code", "NEW-1").build());
        CommonAttachment<?> adapted = codec.fromApi(rawApi);
        assertNotNull(receivedNbtUuid.get());
        assertEquals(receivedNbtUuid.get(), adapted.getId());

        // #7 (Unknown -> resolved branch): same UUID passed to deserializeNbt and adapter
        receivedNbtUuid.set(null);
        CommonUnknownAttachment unknown = CommonUnknownAttachment.fromNbt(
                UUID.randomUUID(), "Deferred Voucher", voucherType, false,
                CompoundBinaryTag.builder().putString("code", "DEF-2").build(),
                AttachmentIcon.defaultIcon(), LocalDateTime.now(), null);
        CommonAttachment<?> resolvedFromUnknown = codec.fromApi(unknown);
        assertNotNull(receivedNbtUuid.get());
        assertEquals(receivedNbtUuid.get(), resolvedFromUnknown.getId());
    }

    @Test
    void commandAttachmentThrowsWhenConsoleCommandRejected(@TempDir Path tempDir) {
        ConfigLoader configLoader = new ConfigLoader(tempDir);
        configLoader.reload();
        AtomicBoolean acceptCommand = new AtomicBoolean(false);
        AtomicReference<String> lastDispatched = new AtomicReference<>();

        MailBox box = new MailBox(configLoader) {
            @Override protected String platformId() { return "test"; }
            @Override protected String pluginVersion() { return "1.0.0"; }
            @Override protected List<String> pluginAuthors() { return List.of("test"); }
            @Override protected Path dataDirectory() { return tempDir; }
            @Override protected ClassLoader pluginClassLoader() { return getClass().getClassLoader(); }

            @Override
            protected PlayerRuntime createPlayerRuntime() {
                PlayerRuntime runtime = mock(PlayerRuntime.class);
                when(runtime.isOnline(org.mockito.ArgumentMatchers.any())).thenReturn(true);
                when(runtime.playerName(org.mockito.ArgumentMatchers.any())).thenReturn("Alex");
                when(runtime.dispatchConsoleCommand(org.mockito.ArgumentMatchers.anyString())).thenAnswer(inv -> {
                    lastDispatched.set(inv.getArgument(0));
                    return acceptCommand.get();
                });
                return runtime;
            }
        };

        box.onLoad();
        box.onEnable();
        try {
            CommonCommandAttachment attachment = new CommonCommandAttachment(
                    "Reward", false, AttachmentIcon.defaultIcon(),
                    LocalDateTime.now(), null, "give {player} diamond 1");

            // #3: false return value must throw so MailServiceImpl rolls back claimed state
            assertThrows(IllegalStateException.class, () -> attachment.apply(UUID.randomUUID()));
            assertEquals("execute as Alex run give Alex diamond 1", lastDispatched.get());

            acceptCommand.set(true);
            assertDoesNotThrow(() -> attachment.apply(UUID.randomUUID()));
        } finally {
            box.onDisable();
        }
    }

    private static Attachment<NbtAttachmentContent> simpleVoucher(
            AttachmentType type, String name, CompoundBinaryTag payload) {
        return new Attachment<>() {
            @Override public AttachmentType type() { return type; }
            @Override public String name() { return name; }
            @Override public Component displayName() { return Component.text(name); }
            @Override public NbtAttachmentContent content() { return new NbtAttachmentContent(type, payload); }
            @Override public MailItem icon() { return null; }
            @Override public Component format() { return Component.text(name); }
            @Override public Duration expireDuration() { return null; }
            @Override public CompoundBinaryTag toNbt() { return payload; }
        };
    }

    @Test
    void legacyThirdPartyNonNbtAttachmentPreservesRawBytesOnResaveAndGzipCollidingMultiByteCurrencyDecodes() {
        // #1: Third-party legacy attachment with non-NBT custom content & empty toNbt()
        AttachmentType ticketType = AttachmentType.of("thirdparty", "ticket");
        record TicketContent(String value) implements AttachmentContent<String> {}
        byte[] rawTicketBytes = "TICKET-RAW-BYTES-777".getBytes(StandardCharsets.UTF_8);

        AttachmentHandler ticketHandler = new AttachmentHandler() {
            @Override public AttachmentType type() { return ticketType; }

            @Override
            public Attachment<?> deserializeNbt(
                    UUID id, String name, boolean received, CompoundBinaryTag payload,
                    MailItem icon, LocalDateTime receivedTime, Duration expireDuration) {
                throw new IllegalArgumentException("NBT not used for legacy ticket");
            }

            @Override
            public Attachment<?> deserializeLegacy(
                    UUID id, String name, boolean received, byte[] rawPayload,
                    MailItem icon, LocalDateTime receivedTime, Duration expireDuration) {
                String code = new String(rawPayload, StandardCharsets.UTF_8);
                return new Attachment<TicketContent>() {
                    @Override public AttachmentType type() { return ticketType; }
                    @Override public String name() { return name; }
                    @Override public Component displayName() { return Component.text(name); }
                    @Override public TicketContent content() { return new TicketContent(code); }
                    @Override public MailItem icon() { return icon; }
                    @Override public Component format() { return Component.text(code); }
                    @Override public Duration expireDuration() { return expireDuration; }
                };
            }

            @Override public boolean claim(UUID playerId, Attachment<?> attachment) { return true; }
        };

        ModuleExtensions extensions = new ModuleExtensions();
        CommonBuiltinAttachmentsModule.registerDefaultHandlers(extensions);
        extensions.registerAttachmentHandler(ticketHandler);
        CommonAttachmentCodec codec = new CommonAttachmentCodec(
                extensions, () -> MailItem.of(Key.key("minecraft:paper")).toGzipBytes());

        CommonAttachment<?> loaded = codec.deserialize(
                ticketType, UUID.randomUUID(), "Concert Ticket", false,
                rawTicketBytes, AttachmentIcon.defaultIcon(), LocalDateTime.now(), null);
        assertFalse(loaded.isUnknown());
        assertEquals("TICKET-RAW-BYTES-777", ((TicketContent) loaded.content()).value());

        // Re-save and reload: original legacy bytes must survive round-trip without turning into empty GZIP NBT
        StoredAttachment resaved = codec.toStoredAttachment(loaded);
        assertArrayEquals(rawTicketBytes, resaved.toBlobBytes());
        CommonAttachment<?> reloaded = codec.fromStoredAttachment(resaved);
        assertFalse(reloaded.isUnknown());
        assertEquals("TICKET-RAW-BYTES-777", ((TicketContent) reloaded.content()).value());

        // #2: >8-byte legacy currency payload starting with GZIP magic (0x1f8b) + currencyId
        byte[] curStr = "vault:default".getBytes(StandardCharsets.UTF_8);
        ByteBuffer gzipMultiBuf = ByteBuffer.allocate(8 + 2 + curStr.length);
        gzipMultiBuf.putLong(0x1f8b000000000000L);
        gzipMultiBuf.putShort((short) curStr.length);
        gzipMultiBuf.put(curStr);
        double expectedAmount = Double.longBitsToDouble(0x1f8b000000000000L);

        CommonAttachment<?> decodedMultiGzip = codec.deserialize(
                AttachmentType.CURRENCY, UUID.randomUUID(), "Gzip Multi", false,
                gzipMultiBuf.array(), AttachmentIcon.defaultIcon(), LocalDateTime.now(), null);
        assertInstanceOf(CommonCurrencyAttachment.class, decodedMultiGzip);
        assertEquals(0, BigDecimal.valueOf(expectedAmount)
                .compareTo(((CommonCurrencyAttachment) decodedMultiGzip).content().amount()));
        assertEquals(CurrencyId.parse("vault:default"),
                ((CommonCurrencyAttachment) decodedMultiGzip).content().currency());
    }

    @Test
    void currencyApplyIsolatesPostDepositNotificationFailureAndMessageApplyChecksShowNotice(@TempDir Path tempDir) {
        ConfigLoader configLoader = new ConfigLoader(tempDir);
        configLoader.reload();
        AtomicBoolean showNoticeResult = new AtomicBoolean(false);
        AtomicBoolean deposited = new AtomicBoolean(false);

        MailBox box = new MailBox(configLoader) {
            @Override protected String platformId() { return "test"; }
            @Override protected String pluginVersion() { return "1.0.0"; }
            @Override protected List<String> pluginAuthors() { return List.of("test"); }
            @Override protected Path dataDirectory() { return tempDir; }
            @Override protected ClassLoader pluginClassLoader() { return getClass().getClassLoader(); }

            @Override
            protected PlayerRuntime createPlayerRuntime() {
                PlayerRuntime runtime = mock(PlayerRuntime.class);
                when(runtime.isOnline(org.mockito.ArgumentMatchers.any())).thenReturn(true);
                when(runtime.playerName(org.mockito.ArgumentMatchers.any())).thenReturn("Alex");
                doThrow(new RuntimeException("Notification channel failed"))
                        .when(runtime).sendMessage(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
                when(runtime.showNotice(
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any()))
                        .thenAnswer(inv -> showNoticeResult.get());
                return runtime;
            }
        };

        box.onLoad();
        box.onEnable();
        try {
            EconomyProvider economy = new EconomyProvider() {
                @Override public String namespace() { return "test"; }
                @Override public boolean isAvailable() { return true; }
                @Override public String defaultCurrency() { return "coin"; }
                @Override public java.util.Set<String> currencies() { return java.util.Set.of("coin"); }
                @Override public String currencyNamePlural(String currency) { return "Coins"; }
                @Override public String format(BigDecimal amount, String currency) { return amount.toPlainString() + " Coins"; }
                @Override public boolean has(UUID playerId, BigDecimal amount, String currency) { return true; }
                @Override public boolean withdraw(UUID playerId, BigDecimal amount, String currency) { return true; }
                @Override public boolean deposit(UUID playerId, BigDecimal amount, String currency) {
                    deposited.set(true);
                    return true;
                }
            };
            box.getExtensions().registerEconomyProvider(economy);

            // #4: Post-deposit sendMessage exception must NOT fail apply()
            CommonCurrencyAttachment currency = new CommonCurrencyAttachment(
                    "Bonus", false, AttachmentIcon.defaultIcon(),
                    LocalDateTime.now(), null, new BigDecimal("100"), CurrencyId.parse("test:coin"));
            assertDoesNotThrow(() -> currency.apply(UUID.randomUUID()));
            assertTrue(deposited.get());

            // #7: CommonMessageAttachment throws if showNotice returns false, succeeds when true
            CommonMessageAttachment msg = new CommonMessageAttachment(
                    "Notice", false, AttachmentIcon.defaultIcon(),
                    LocalDateTime.now(), null, Component.text("Hello"));
            assertThrows(IllegalStateException.class, () -> msg.apply(UUID.randomUUID()));

            showNoticeResult.set(true);
            assertDoesNotThrow(() -> msg.apply(UUID.randomUUID()));
        } finally {
            box.onDisable();
        }
    }
}
