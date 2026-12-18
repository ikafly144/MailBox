package net.sabafly.mailbox.paper.module.extension;

import net.sabafly.mailbox.paper.mail.attachments.CurrencyAttachment;
import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.paper.notification.MailNotification;
import net.sabafly.mailbox.paper.notification.NotificationChannel;
import net.sabafly.mailbox.common.storage.jdbc.JdbcDataStore;
import net.sabafly.mailbox.api.attachment.AttachmentType;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ModuleExtensionsTest {

    @Test
    void resolvesMultipleNamespacedCurrenciesAndRespectsPriorityAndUnregister() {
        var extensions = new ModuleExtensions();
        assertFalse(extensions.hasAvailableEconomy());
        assertEquals(EconomyProvider.NO_OP, extensions.primaryEconomy());

        EconomyProvider vault = stubEconomy("vault", 0, "default", Set.of("default"), "$");
        EconomyProvider coins = stubEconomy("coinsengine", 10, "gold", Set.of("gold", "gems"), "C");

        ExtensionRegistration vaultReg = extensions.registerEconomyProvider(vault);
        ExtensionRegistration coinsReg = extensions.registerEconomyProvider(coins);

        assertTrue(extensions.hasAvailableEconomy());
        // Highest priority provider is primary
        assertSame(coins, extensions.primaryEconomy());
        ResolvedCurrency defaultResolved = extensions.resolveCurrency(null).orElseThrow();
        assertEquals(CurrencyId.parse("coinsengine:gold"), defaultResolved.id());
        assertEquals("C:15.0:gold", defaultResolved.format(15.0));

        // Same namespace provides multiple currencies
        ResolvedCurrency gems = extensions.resolveCurrency(CurrencyId.parse("coinsengine:gems")).orElseThrow();
        assertSame(coins, gems.provider());
        assertEquals("C:50.0:gems", gems.format(50.0));

        // Other namespace still independently resolvable
        ResolvedCurrency vaultCurrency = extensions.resolveCurrency(CurrencyId.parse("vault:default")).orElseThrow();
        assertSame(vault, vaultCurrency.provider());
        assertEquals("$:10.0:default", vaultCurrency.format(10.0));

        // Unknown currency in known namespace returns empty
        assertTrue(extensions.resolveCurrency(CurrencyId.parse("coinsengine:unknown")).isEmpty());

        // availableCurrencies lists all 3 currencies across both namespaces
        List<CurrencyId> allIds = extensions.availableCurrencies().stream().map(ResolvedCurrency::id).toList();
        assertEquals(3, allIds.size());
        assertTrue(allIds.contains(CurrencyId.parse("coinsengine:gold")));
        assertTrue(allIds.contains(CurrencyId.parse("coinsengine:gems")));
        assertTrue(allIds.contains(CurrencyId.parse("vault:default")));

        // Unregistering coins falls back to vault cleanly
        coinsReg.unregister();
        assertSame(vault, extensions.primaryEconomy());
        assertTrue(extensions.resolveCurrency(CurrencyId.parse("coinsengine:gems")).isEmpty());

        // Calling unregister again is idempotent and does not disturb vault
        coinsReg.unregister();
        assertSame(vault, extensions.primaryEconomy());

        vaultReg.unregister();
        assertFalse(extensions.hasAvailableEconomy());
    }

    @Test
    void chainsPlaceholderResolversByPriorityAndIsolatesFailures() {
        var extensions = new ModuleExtensions();
        OfflinePlayer player = Mockito.mock(OfflinePlayer.class);

        ExtensionRegistration lowReg = extensions.registerPlaceholderResolver(new PlaceholderResolver() {
            @Override
            public String id() {
                return "low";
            }

            @Override
            public int priority() {
                return 0;
            }

            @Override
            public String resolve(OfflinePlayer p, String text) {
                return text.replace("{second}", "world");
            }
        });
        extensions.registerPlaceholderResolver(new PlaceholderResolver() {
            @Override
            public String id() {
                return "broken";
            }

            @Override
            public int priority() {
                return 5;
            }

            @Override
            public String resolve(OfflinePlayer p, String text) {
                throw new RuntimeException("boom");
            }
        });
        extensions.registerPlaceholderResolver(new PlaceholderResolver() {
            @Override
            public String id() {
                return "high";
            }

            @Override
            public int priority() {
                return 10;
            }

            @Override
            public String resolve(OfflinePlayer p, String text) {
                return text.replace("{first}", "hello {second}");
            }
        });

        assertEquals("hello world!", extensions.resolvePlaceholders(player, "{first}!"));

        lowReg.unregister();
        assertEquals("hello {second}!", extensions.resolvePlaceholders(player, "{first}!"));
    }

    @Test
    void notificationChannelsDeduplicateByPriorityAndUnregisterCleanly() {
        var extensions = new ModuleExtensions();
        NotificationChannel lowChat = stubChannel("chat", 0, true);
        NotificationChannel highChat = stubChannel("chat", 10, true);
        NotificationChannel toast = stubChannel("toast", 5, true);

        ExtensionRegistration lowReg = extensions.registerNotificationChannel(lowChat);
        ExtensionRegistration highReg = extensions.registerNotificationChannel(highChat);
        ExtensionRegistration toastReg = extensions.registerNotificationChannel(toast);

        assertEquals(2, extensions.availableNotificationChannels().size());
        assertSame(highChat, extensions.notificationChannel("chat").orElseThrow());
        assertSame(toast, extensions.notificationChannel("toast").orElseThrow());

        highReg.unregister();
        assertSame(lowChat, extensions.notificationChannel("chat").orElseThrow());

        lowReg.unregister();
        toastReg.unregister();
        assertTrue(extensions.availableNotificationChannels().isEmpty());
    }

    private static NotificationChannel stubChannel(String id, int priority, boolean available) {
        return new NotificationChannel() {
            @Override
            public String id() { return id; }
            @Override
            public Component displayName() { return Component.text(id); }
            @Override
            public int priority() { return priority; }
            @Override
            public boolean isAvailable() { return available; }
            @Override
            public void send(Player player, MailNotification notification) {}
        };
    }

    @Test
    void currencyAttachmentRoundTripsLegacyAndV1BigDecimalBinaryFormats() {
        ItemStack icon = Mockito.mock(ItemStack.class);

        // Legacy 8-byte double payload (null currency) decodes cleanly to BigDecimal
        byte[] legacyBytes = ByteBuffer.allocate(8).putDouble(42.5).array();
        var legacy = CurrencyAttachment.decodePayload(legacyBytes);
        assertEquals(0, new BigDecimal("42.5").compareTo(legacy.amount()));
        assertNull(legacy.currency());

        // High-precision v1 BigDecimal + namespaced currency round-trip
        CurrencyId gems = CurrencyId.parse("coinsengine:gems");
        BigDecimal precise = new BigDecimal("12345678901234567890.123456");
        CurrencyAttachment custom = new CurrencyAttachment("precise", false, icon, null, null, precise, gems);
        byte[] encoded = custom.serialize();
        assertTrue(encoded.length > 8);

        var decoded = CurrencyAttachment.decodePayload(encoded);
        assertEquals(0, precise.compareTo(decoded.amount()));
        assertEquals(gems, decoded.currency());

        // v1 BigDecimal with null currency
        byte[] defaultEncoded = CurrencyAttachment.encodePayload(new BigDecimal("100"), null);
        var defaultDecoded = CurrencyAttachment.decodePayload(defaultEncoded);
        assertEquals(0, new BigDecimal("100").compareTo(defaultDecoded.amount()));
        assertNull(defaultDecoded.currency());

        // Legacy 8-byte double whose leading 4 bytes match V1_MAGIC ('M','B','C',1)
        byte[] magicCollidingLegacy = new byte[] { 'M', 'B', 'C', 1, 0, 0, 0, 0 };
        double expectedDouble = ByteBuffer.wrap(magicCollidingLegacy).getDouble();
        var magicDecoded = CurrencyAttachment.decodePayload(magicCollidingLegacy);
        assertEquals(0, BigDecimal.valueOf(expectedDouble).compareTo(magicDecoded.amount()));
        assertNull(magicDecoded.currency());

        // Extreme scientific notation is rejected before calling toPlainString()
        assertTrue(CurrencyAttachment.isValidPlainLength(new BigDecimal("1e2")));
        assertEquals(22L, CurrencyAttachment.plainStringLength(new BigDecimal("1e-20")));
        BigDecimal hugeNegExp = new BigDecimal("1e-100000000");
        assertFalse(CurrencyAttachment.isValidPlainLength(hugeNegExp));
        assertThrows(IllegalArgumentException.class,
                () -> CurrencyAttachment.encodePayload(hugeNegExp, null));
    }

    @Test
    void duplicateRegistrationUnregistersOnlyItsOwnHandleAndEnforcesChannelIdLength() {
        ModuleExtensions extensions = new ModuleExtensions();
        EconomyProvider vault = stubEconomy("vault", 0, "default", Set.of("default"), "$");

        // Register, unregister, re-register same instance, then call old handle unregister()
        var r1 = extensions.registerEconomyProvider(vault);
        r1.unregister();
        var r2 = extensions.registerEconomyProvider(vault);
        r1.unregister(); // must NOT remove r2
        assertTrue(extensions.hasAvailableEconomy());
        r2.unregister();
        assertFalse(extensions.hasAvailableEconomy());

        // Channel ID length validation (64 allowed, 65 rejected)
        String id64 = "a".repeat(NotificationChannel.MAX_ID_LENGTH);
        String id65 = "a".repeat(NotificationChannel.MAX_ID_LENGTH + 1);
        var reg64 = extensions.registerNotificationChannel(stubChannel(id64, 0, true));
        assertTrue(extensions.notificationChannel(id64).isPresent());
        reg64.unregister();
        assertThrows(IllegalArgumentException.class,
                () -> extensions.registerNotificationChannel(stubChannel(id65, 0, true)));
        assertThrows(IllegalArgumentException.class,
                () -> extensions.registerNotificationChannel(stubChannel("*", 0, true)));
        assertThrows(IllegalArgumentException.class,
                () -> extensions.registerNotificationChannel(stubChannel(" * ", 0, true)));
        assertThrows(IllegalArgumentException.class,
                () -> extensions.registerNotificationChannel(stubChannel("   ", 0, true)));
    }

    @Test
    void parseAttachmentTypeMapsLegacyVaultValueToCurrency() {
        assertEquals(AttachmentType.CURRENCY, JdbcDataStore.parseAttachmentType("VAULT_VALUE"));
        assertEquals(AttachmentType.CURRENCY, JdbcDataStore.parseAttachmentType("CURRENCY"));
        assertEquals(AttachmentType.ITEM, JdbcDataStore.parseAttachmentType("ITEM"));
    }


    @Test
    void placeholderResolutionIsolatesAvailabilityPriorityAndIdFailures() {
        var extensions = new ModuleExtensions();
        OfflinePlayer player = Mockito.mock(OfflinePlayer.class);

        extensions.registerPlaceholderResolver(new PlaceholderResolver() {
            @Override public String id() { throw new IllegalStateException("id boom"); }
            @Override public boolean isAvailable() { throw new RuntimeException("avail boom"); }
            @Override public String resolve(OfflinePlayer p, String text) { return text; }
        });
        extensions.registerPlaceholderResolver(new PlaceholderResolver() {
            @Override public String id() { throw new IllegalStateException("id boom 2"); }
            @Override public int priority() { throw new RuntimeException("priority boom"); }
            @Override public String resolve(OfflinePlayer p, String text) { return text; }
        });
        extensions.registerPlaceholderResolver(new PlaceholderResolver() {
            @Override public String id() { throw new IllegalStateException("id boom 3"); }
            @Override public String resolve(OfflinePlayer p, String text) { throw new RuntimeException("resolve boom"); }
        });
        extensions.registerPlaceholderResolver(new PlaceholderResolver() {
            @Override public String id() { return "healthy"; }
            @Override public String resolve(OfflinePlayer p, String text) { return text.replace("{ok}", "YES"); }
        });

        assertTrue(extensions.hasAvailablePlaceholderResolver());
        assertEquals("status=YES", extensions.resolvePlaceholders(player, "status={ok}"));
    }

    private static EconomyProvider stubEconomy(
            String namespace, int priority, String defaultCurrency, Set<String> currencies, String prefix) {
        return new EconomyProvider() {
            @Override
            public String namespace() {
                return namespace;
            }

            @Override
            public int priority() {
                return priority;
            }

            @Override
            public boolean isAvailable() {
                return true;
            }

            @Override
            public String defaultCurrency() {
                return defaultCurrency;
            }

            @Override
            public Set<String> currencies() {
                return currencies;
            }

            @Override
            public String currencyNamePlural(String currency) {
                return currency;
            }

            @Override
            public String format(BigDecimal amount, String currency) {
                return prefix + ":" + amount + ":" + currency;
            }

            @Override
            public boolean has(Player player, BigDecimal amount, String currency) {
                return true;
            }

            @Override
            public boolean withdraw(Player player, BigDecimal amount, String currency) {
                return true;
            }

            @Override
            public boolean deposit(Player player, BigDecimal amount, String currency) {
                return true;
            }
        };
    }
}
