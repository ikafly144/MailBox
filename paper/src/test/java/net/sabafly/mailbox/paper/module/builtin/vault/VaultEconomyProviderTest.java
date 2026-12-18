package net.sabafly.mailbox.paper.module.builtin.vault;

import net.milkbowl.vault2.economy.Economy;
import net.milkbowl.vault2.economy.EconomyResponse;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VaultEconomyProviderTest {

    @Test
    void singleCurrencyDelegatesToVaultUnlockedDefaultMethods() {
        Economy economy = Mockito.mock(Economy.class);
        Player player = Mockito.mock(Player.class);
        UUID uuid = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(uuid);

        when(economy.isEnabled()).thenReturn(true);
        when(economy.hasMultiCurrencySupport()).thenReturn(false);
        when(economy.getDefaultCurrency("MailBox")).thenReturn("Coins");
        when(economy.defaultCurrencyNamePlural("MailBox")).thenReturn("Coins");
        when(economy.format("MailBox", new BigDecimal("12.50"))).thenReturn("$12.50");
        when(economy.has("MailBox", uuid, new BigDecimal("12.50"))).thenReturn(true);
        when(economy.withdraw("MailBox", uuid, new BigDecimal("12.50")))
                .thenReturn(new EconomyResponse(new BigDecimal("12.50"), BigDecimal.ZERO, EconomyResponse.ResponseType.SUCCESS, ""));
        when(economy.deposit("MailBox", uuid, new BigDecimal("12.50")))
                .thenReturn(new EconomyResponse(new BigDecimal("12.50"), new BigDecimal("12.50"), EconomyResponse.ResponseType.SUCCESS, ""));

        var provider = new VaultEconomyProvider(economy, "MailBox", null, _ -> player.getWorld() != null ? player.getWorld().getName() : null);
        assertEquals("vault2", provider.namespace());
        assertEquals(10, provider.priority());
        assertTrue(provider.isAvailable());
        assertEquals("coins", provider.defaultCurrency());
        assertEquals(Set.of("coins"), provider.currencies());
        assertEquals("Coins", provider.currencyNamePlural("coins"));
        assertEquals("$12.50", provider.format(new BigDecimal("12.50"), "coins"));
        assertTrue(provider.has(uuid, new BigDecimal("12.50"), "coins"));
        assertTrue(provider.withdraw(uuid, new BigDecimal("12.50"), "coins"));
        assertTrue(provider.deposit(uuid, new BigDecimal("12.50"), "coins"));

        verify(economy).withdraw("MailBox", uuid, new BigDecimal("12.50"));
        verify(economy).deposit("MailBox", uuid, new BigDecimal("12.50"));
    }

    @Test
    void multiCurrencyExposesAllCurrenciesAndPassesWorldAndRawCurrency() {
        Economy economy = Mockito.mock(Economy.class);
        Player player = Mockito.mock(Player.class);
        World world = Mockito.mock(World.class);
        UUID uuid = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getWorld()).thenReturn(world);
        when(world.getName()).thenReturn("world");

        when(economy.isEnabled()).thenReturn(true);
        when(economy.hasMultiCurrencySupport()).thenReturn(true);
        when(economy.getDefaultCurrency("MailBox")).thenReturn("Gold");
        when(economy.defaultCurrencyNamePlural("MailBox")).thenReturn("Gold");
        when(economy.currencies()).thenReturn(List.of("Gold", "Gems"));
        when(economy.format("MailBox", new BigDecimal("50"), "Gems")).thenReturn("50 Gems");
        when(economy.has("MailBox", uuid, "world", "Gems", new BigDecimal("50"))).thenReturn(true);
        when(economy.withdraw("MailBox", uuid, "world", "Gems", new BigDecimal("50")))
                .thenReturn(new EconomyResponse(new BigDecimal("50"), BigDecimal.ZERO, EconomyResponse.ResponseType.SUCCESS, ""));
        when(economy.deposit("MailBox", uuid, "world", "Gems", new BigDecimal("50")))
                .thenReturn(new EconomyResponse(new BigDecimal("50"), new BigDecimal("50"), EconomyResponse.ResponseType.SUCCESS, ""));

        var provider = new VaultEconomyProvider(economy, "MailBox", null, _ -> player.getWorld() != null ? player.getWorld().getName() : null);
        assertEquals("gold", provider.defaultCurrency());
        assertEquals(Set.of("gold", "gems"), provider.currencies());
        assertEquals("Gems", provider.currencyNamePlural("gems"));
        assertEquals("50 Gems", provider.format(new BigDecimal("50"), "gems"));
        assertTrue(provider.has(uuid, new BigDecimal("50"), "gems"));
        assertTrue(provider.withdraw(uuid, new BigDecimal("50"), "gems"));
        assertTrue(provider.deposit(uuid, new BigDecimal("50"), "gems"));

        verify(economy).withdraw("MailBox", uuid, "world", "Gems", new BigDecimal("50"));
        verify(economy).deposit("MailBox", uuid, "world", "Gems", new BigDecimal("50"));
    }

    @Test
    void disambiguatesCollidingCurrenciesAndSatisfiesCurrencyIdConstraints() {
        Economy economy = Mockito.mock(Economy.class);
        Player player = Mockito.mock(Player.class);
        World world = Mockito.mock(World.class);
        UUID uuid = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getWorld()).thenReturn(world);
        when(world.getName()).thenReturn("world_a");

        String longName = "SuperLongCurrencyName_" + "x".repeat(80);
        when(economy.isEnabled()).thenReturn(true);
        when(economy.hasMultiCurrencySupport()).thenReturn(true);
        when(economy.getDefaultCurrency("MailBox")).thenReturn("Gold_Coins");
        when(economy.currencies()).thenReturn(List.of("Gold Coins", "Gold_Coins", "$Gold", longName));
        when(economy.withdraw(eq("MailBox"), eq(uuid), anyString(), anyString(), any()))
                .thenReturn(new EconomyResponse(BigDecimal.TEN, BigDecimal.ZERO, EconomyResponse.ResponseType.SUCCESS, ""));
        when(economy.deposit(eq("MailBox"), eq(uuid), anyString(), anyString(), any()))
                .thenReturn(new EconomyResponse(BigDecimal.TEN, BigDecimal.TEN, EconomyResponse.ResponseType.SUCCESS, ""));

        var provider = new VaultEconomyProvider(economy, "MailBox", null, _ -> player.getWorld() != null ? player.getWorld().getName() : null);
        Set<String> keys = provider.currencies();
        assertEquals(4, keys.size(), "Colliding currencies must map to distinct keys");
        for (String key : keys) {
            assertDoesNotThrow(() -> new CurrencyId("vault2", key));
        }

        String defKey = provider.defaultCurrency();
        assertTrue(keys.contains(defKey));
        assertTrue(provider.withdraw(uuid, "world_a", BigDecimal.TEN, defKey));
        verify(economy).withdraw("MailBox", uuid, "world_a", "Gold_Coins", BigDecimal.TEN);

        // Simulate player changing to world_b before refunding to original world_a
        when(world.getName()).thenReturn("world_b");
        assertTrue(provider.deposit(uuid, "world_a", BigDecimal.TEN, defKey));
        verify(economy).deposit("MailBox", uuid, "world_a", "Gold_Coins", BigDecimal.TEN);
    }

    @Test
    void preservesExistingCurrencyIdWhenCollidingCurrencyAddedAndPersistsAcrossRestart(@TempDir Path tempDir) {
        Path mappingFile = tempDir.resolve("currencies.yml");
        Economy economy = Mockito.mock(Economy.class);
        Player player = Mockito.mock(Player.class);
        World world = Mockito.mock(World.class);
        UUID uuid = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getWorld()).thenReturn(world);
        when(world.getName()).thenReturn("world");

        AtomicReference<List<String>> activeCurrencies = new AtomicReference<>(List.of("Gold Coins"));
        when(economy.isEnabled()).thenReturn(true);
        when(economy.hasMultiCurrencySupport()).thenReturn(true);
        when(economy.getDefaultCurrency("MailBox")).thenReturn("Gold Coins");
        when(economy.currencies()).thenAnswer(_ -> activeCurrencies.get());
        when(economy.deposit(eq("MailBox"), eq(uuid), anyString(), anyString(), any()))
                .thenReturn(new EconomyResponse(BigDecimal.TEN, BigDecimal.TEN, EconomyResponse.ResponseType.SUCCESS, ""));

        var provider = new VaultEconomyProvider(economy, "MailBox", mappingFile, _ -> player.getWorld() != null ? player.getWorld().getName() : null);
        assertEquals("gold_coins", provider.defaultCurrency());
        assertEquals(Set.of("gold_coins"), provider.currencies());

        // Add colliding currency later: existing "Gold Coins" must keep "gold_coins"
        activeCurrencies.set(List.of("Gold_Coins", "Gold Coins"));
        Set<String> afterAdd = provider.currencies();
        assertEquals(2, afterAdd.size());
        assertTrue(afterAdd.contains("gold_coins"));
        assertEquals("gold_coins", provider.defaultCurrency());
        assertTrue(provider.deposit(uuid, BigDecimal.TEN, "gold_coins"));
        verify(economy).deposit("MailBox", uuid, "world", "Gold Coins", BigDecimal.TEN);

        // Recreate provider from persisted currencies.yml with reversed enumeration order
        var reloaded = new VaultEconomyProvider(economy, "MailBox", mappingFile, _ -> "world");
        assertEquals("gold_coins", reloaded.defaultCurrency());
        assertEquals(afterAdd, reloaded.currencies());
        assertTrue(reloaded.deposit(uuid, BigDecimal.ONE, "gold_coins"));
        verify(economy).deposit("MailBox", uuid, "world", "Gold Coins", BigDecimal.ONE);
    }

    @Test
    void assignsIdenticalKeysRegardlessOfCurrencyEnumerationOrder() {
        List<String> forward = List.of("Gold Coins", "Gold_Coins", "gold_coins_4e531d87");
        List<String> reversed = List.of("gold_coins_4e531d87", "Gold_Coins", "Gold Coins");

        Economy econ1 = Mockito.mock(Economy.class);
        when(econ1.isEnabled()).thenReturn(true);
        when(econ1.hasMultiCurrencySupport()).thenReturn(true);
        when(econ1.getDefaultCurrency("MailBox")).thenReturn("Gold Coins");
        when(econ1.currencies()).thenReturn(forward);

        Economy econ2 = Mockito.mock(Economy.class);
        when(econ2.isEnabled()).thenReturn(true);
        when(econ2.hasMultiCurrencySupport()).thenReturn(true);
        when(econ2.getDefaultCurrency("MailBox")).thenReturn("Gold Coins");
        when(econ2.currencies()).thenReturn(reversed);

        var p1 = new VaultEconomyProvider(econ1, "MailBox");
        var p2 = new VaultEconomyProvider(econ2, "MailBox");

        assertEquals(p1.currencies(), p2.currencies());
        assertEquals(p1.defaultCurrency(), p2.defaultCurrency());
        for (String key : p1.currencies()) {
            assertEquals(p1.currencyNamePlural(key), p2.currencyNamePlural(key));
        }
    }

    @Test
    void doesNotExposeUnsavedCurrencyIdsWhenPersistFailsAndRetriesAfterRecovery(@TempDir Path tempDir)
            throws Exception {
        // Make parent path a regular file so createDirectories / saving fails initially
        Path blockingFile = tempDir.resolve("blocked");
        Files.writeString(blockingFile, "not-a-directory");
        Path mappingFile = blockingFile.resolve("currencies.yml");

        Economy economy = Mockito.mock(Economy.class);
        when(economy.isEnabled()).thenReturn(true);
        when(economy.hasMultiCurrencySupport()).thenReturn(true);
        when(economy.getDefaultCurrency("MailBox")).thenReturn("Gold_Coins");
        when(economy.currencies()).thenReturn(List.of("Gold_Coins"));

        var provider = new VaultEconomyProvider(economy, "MailBox", mappingFile, _ -> null);
        assertTrue(provider.currencies().isEmpty(),
                "Unsaved currency IDs must not be exposed when persistence fails");

        // Recover storage location: subsequent lookup must retry and persist
        Files.delete(blockingFile);
        assertEquals(Set.of("gold_coins"), provider.currencies());
        assertEquals("gold_coins", provider.defaultCurrency());
        assertTrue(Files.exists(mappingFile));

        // After restart with "Gold Coins" added, persisted "Gold_Coins" -> "gold_coins" wins
        when(economy.currencies()).thenReturn(List.of("Gold Coins", "Gold_Coins"));
        var reloaded = new VaultEconomyProvider(economy, "MailBox", mappingFile, _ -> "world");
        assertEquals("gold_coins", reloaded.defaultCurrency());
        assertTrue(reloaded.currencies().contains("gold_coins"));
        assertEquals(2, reloaded.currencies().size());
    }

    @Test
    void doesNotFallbackDefaultToAnotherPersistedCurrencyWhenNewDefaultCannotBeSaved(@TempDir Path tempDir)
            throws Exception {
        Path mappingFile = tempDir.resolve("currencies.yml");
        Economy economy = Mockito.mock(Economy.class);
        Player player = Mockito.mock(Player.class);
        World world = Mockito.mock(World.class);
        UUID uuid = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getWorld()).thenReturn(world);
        when(world.getName()).thenReturn("world");

        when(economy.isEnabled()).thenReturn(true);
        when(economy.hasMultiCurrencySupport()).thenReturn(true);
        when(economy.getDefaultCurrency("MailBox")).thenReturn("Default");
        when(economy.currencies()).thenReturn(List.of("Default"));
        when(economy.deposit(eq("MailBox"), eq(uuid), anyString(), anyString(), any()))
                .thenReturn(new EconomyResponse(BigDecimal.TEN, BigDecimal.TEN, EconomyResponse.ResponseType.SUCCESS, ""));

        // Persist "Default" -> "default" first
        var initial = new VaultEconomyProvider(economy, "MailBox", mappingFile);
        assertEquals(Set.of("default"), initial.currencies());
        assertEquals("default", initial.defaultCurrency());
        assertTrue(Files.exists(mappingFile));

        // Now simulate backend changing default currency to "Gold" while persistence fails
        // (use a read-only copy in a directory where creating a sibling temp file fails:
        //  easier and root-safe: replace mappingFile's parent? Wait: create a subdir whose path
        //  is replaced with a regular file after loading? Instead, pre-populate mappingFile,
        //  construct provider, then make mappingFile a directory or point a second provider
        //  where save fails? Actually, loadPersistedMapping reads mappingFile at construction;
        //  after construction, replacing mappingFile with a directory makes Files.move/write fail!)
        var provider = new VaultEconomyProvider(economy, "MailBox", mappingFile, _ -> player.getWorld() != null ? player.getWorld().getName() : null);
        // Replace mappingFile with a directory containing a file so Files.move(..., REPLACE_EXISTING) fails reliably even as root
        Files.delete(mappingFile);
        Files.createDirectory(mappingFile);
        Files.writeString(mappingFile.resolve("keep"), "block-replace");

        when(economy.getDefaultCurrency("MailBox")).thenReturn("Gold");
        when(economy.currencies()).thenReturn(List.of("Default", "Gold"));

        ModuleExtensions extensions = new ModuleExtensions();
        extensions.registerEconomyProvider(provider);

        // Unsaved default "Gold" must NOT resolve to "default" (which belongs to "Default")
        assertTrue(provider.resolveDefaultCurrency().isEmpty());
        assertTrue(extensions.resolveCurrency(null).isEmpty());

        // Explicit persisted currency "vault2:default" must still resolve to "Default"
        var explicit = extensions.resolveCurrency(CurrencyId.parse("vault2:default"));
        assertTrue(explicit.isPresent());
        assertEquals(Set.of("default"), provider.currencies());
        assertTrue(provider.deposit(uuid, BigDecimal.TEN, "default"));
        verify(economy).deposit("MailBox", uuid, "world", "Default", BigDecimal.TEN);
    }

    @Test
    void singleCurrencyModeAllowsOnlyCurrentDefaultKeyEvenIfOtherCurrenciesWerePersisted(@TempDir Path tempDir) {
        Path mappingFile = tempDir.resolve("currencies.yml");
        Economy economy = Mockito.mock(Economy.class);
        when(economy.isEnabled()).thenReturn(true);
        when(economy.hasMultiCurrencySupport()).thenReturn(true);
        when(economy.getDefaultCurrency("MailBox")).thenReturn("Gold");
        when(economy.currencies()).thenReturn(List.of("Gold", "Gems"));

        var initial = new VaultEconomyProvider(economy, "MailBox", mappingFile);
        assertEquals(Set.of("gold", "gems"), initial.currencies());

        // Backend switches to single-currency mode with "Gems" as default
        when(economy.hasMultiCurrencySupport()).thenReturn(false);
        when(economy.getDefaultCurrency("MailBox")).thenReturn("Gems");

        var singleMode = new VaultEconomyProvider(economy, "MailBox", mappingFile);
        assertTrue(singleMode.supportsCurrency("gems"));
        assertFalse(singleMode.supportsCurrency("gold"),
                "Single-currency mode must not accept stale persisted keys for other currencies");
        assertEquals(Set.of("gems"), singleMode.currencies());
    }
}
