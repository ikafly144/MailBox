package net.sabafly.mailbox.paper.module.builtin.vault;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.sabafly.mailbox.common.module.extension.ModuleExtensions;
import net.sabafly.mailbox.api.extension.ResolvedCurrency;
import java.util.UUID;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("deprecation")
class LegacyVaultEconomyProviderTest {

    @Test
    void delegatesSingleCurrencyAndWorldOperationsToLegacyVault() {
        Economy economy = Mockito.mock(Economy.class);
        Player player = Mockito.mock(Player.class);

        when(economy.isEnabled()).thenReturn(true);
        when(economy.currencyNamePlural()).thenReturn("Coins");
        when(economy.format(12.5)).thenReturn("$12.50");
        when(economy.has(player, 12.5)).thenReturn(true);
        when(economy.has(player, "world_nether", 12.5)).thenReturn(true);
        when(economy.withdrawPlayer(player, 12.5))
                .thenReturn(new EconomyResponse(12.5, 0.0, EconomyResponse.ResponseType.SUCCESS, ""));
        when(economy.withdrawPlayer(player, "world_nether", 12.5))
                .thenReturn(new EconomyResponse(12.5, 0.0, EconomyResponse.ResponseType.SUCCESS, ""));
        when(economy.depositPlayer(player, 12.5))
                .thenReturn(new EconomyResponse(12.5, 12.5, EconomyResponse.ResponseType.SUCCESS, ""));
        when(economy.depositPlayer(player, "world_nether", 12.5))
                .thenReturn(new EconomyResponse(12.5, 12.5, EconomyResponse.ResponseType.SUCCESS, ""));

        UUID playerId = UUID.randomUUID();
        var provider = new LegacyVaultEconomyProvider(economy, _ -> player);
        assertEquals("vault", provider.namespace());
        assertEquals(0, provider.priority());
        assertTrue(provider.isAvailable());
        assertEquals("default", provider.defaultCurrency());
        assertEquals(Set.of("default"), provider.currencies());
        assertEquals("Coins", provider.currencyNamePlural("default"));
        assertEquals("$12.50", provider.format(new BigDecimal("12.50"), "default"));

        assertTrue(provider.has(playerId, new BigDecimal("12.50"), "default"));
        assertTrue(provider.has(playerId, "world_nether", new BigDecimal("12.50"), "default"));
        assertTrue(provider.withdraw(playerId, new BigDecimal("12.50"), "default"));
        assertTrue(provider.withdraw(playerId, "world_nether", new BigDecimal("12.50"), "default"));
        assertTrue(provider.deposit(playerId, new BigDecimal("12.50"), "default"));
        assertTrue(provider.deposit(playerId, "world_nether", new BigDecimal("12.50"), "default"));

        verify(economy).withdrawPlayer(player, 12.5);
        verify(economy).withdrawPlayer(player, "world_nether", 12.5);
        verify(economy).depositPlayer(player, 12.5);
        verify(economy).depositPlayer(player, "world_nether", 12.5);
    }

    @Test
    void rejectsOverflowingAndNegativeAmountsSafely() {
        Economy economy = Mockito.mock(Economy.class);
        Player player = Mockito.mock(Player.class);
        UUID playerId = UUID.randomUUID();
        var provider = new LegacyVaultEconomyProvider(economy, _ -> player);

        BigDecimal huge = new BigDecimal("1e400");
        BigDecimal negative = new BigDecimal("-5");

        assertFalse(provider.has(playerId, huge, "default"));
        assertFalse(provider.withdraw(playerId, huge, "default"));
        assertFalse(provider.deposit(playerId, huge, "default"));
        assertFalse(provider.has(playerId, negative, "default"));
        assertFalse(provider.withdraw(playerId, negative, "default"));
        assertFalse(provider.deposit(playerId, negative, "default"));
        assertEquals(huge.toPlainString(), provider.format(huge, "default"));

        verifyNoInteractions(economy);
    }

    @Test
    void coexistsWithVault2ProviderWithVault2AsPrimary() {
        net.milkbowl.vault2.economy.Economy vault2 = Mockito.mock(net.milkbowl.vault2.economy.Economy.class);
        when(vault2.isEnabled()).thenReturn(true);
        when(vault2.hasMultiCurrencySupport()).thenReturn(true);
        when(vault2.getDefaultCurrency("MailBox")).thenReturn("Gold");
        when(vault2.currencies()).thenReturn(List.of("Gold", "Gems"));

        Economy legacy = Mockito.mock(Economy.class);
        when(legacy.isEnabled()).thenReturn(true);

        var vault2Provider = new VaultEconomyProvider(vault2, "MailBox");
        var legacyProvider = new LegacyVaultEconomyProvider(legacy);

        ModuleExtensions extensions = new ModuleExtensions();
        extensions.registerEconomyProvider(legacyProvider);
        extensions.registerEconomyProvider(vault2Provider);

        // Vault2 has higher priority and becomes primary
        assertSame(vault2Provider, extensions.primaryEconomy());
        assertEquals(CurrencyId.parse("vault2:gold"), extensions.resolveCurrency(null).orElseThrow().id());

        // Both vault2:* and vault:default are independently resolvable and listed
        assertSame(vault2Provider, extensions.resolveCurrency(CurrencyId.parse("vault2:gems")).orElseThrow().provider());
        assertSame(legacyProvider, extensions.resolveCurrency(CurrencyId.parse("vault:default")).orElseThrow().provider());

        List<CurrencyId> all = extensions.availableCurrencies().stream().map(ResolvedCurrency::id).toList();
        assertEquals(List.of(
                CurrencyId.parse("vault2:gold"),
                CurrencyId.parse("vault2:gems"),
                CurrencyId.parse("vault:default")), all);
    }

    @Test
    void rejectsPrecisionLosingAmountsWhileAcceptingExactDecimalAmounts() {
        Economy economy = Mockito.mock(Economy.class);
        Player player = Mockito.mock(Player.class);
        when(economy.isEnabled()).thenReturn(true);
        when(economy.has(player, 0.1)).thenReturn(true);
        when(economy.withdrawPlayer(player, 0.1))
                .thenReturn(new EconomyResponse(0.1, 0.0, EconomyResponse.ResponseType.SUCCESS, ""));
        when(economy.depositPlayer(player, 0.1))
                .thenReturn(new EconomyResponse(0.1, 0.1, EconomyResponse.ResponseType.SUCCESS, ""));
        when(economy.has(player, 12.5)).thenReturn(true);
        when(economy.withdrawPlayer(player, 12.5))
                .thenReturn(new EconomyResponse(12.5, 0.0, EconomyResponse.ResponseType.SUCCESS, ""));
        when(economy.depositPlayer(player, 12.5))
                .thenReturn(new EconomyResponse(12.5, 12.5, EconomyResponse.ResponseType.SUCCESS, ""));

        UUID playerId = UUID.randomUUID();
        var provider = new LegacyVaultEconomyProvider(economy, _ -> player);

        BigDecimal roundedInteger = new BigDecimal("9007199254740993");
        BigDecimal underflow = new BigDecimal("1e-400");

        assertFalse(provider.has(playerId, roundedInteger, "default"));
        assertFalse(provider.withdraw(playerId, roundedInteger, "default"));
        assertFalse(provider.deposit(playerId, roundedInteger, "default"));
        assertFalse(provider.has(playerId, underflow, "default"));
        assertFalse(provider.withdraw(playerId, underflow, "default"));
        assertFalse(provider.deposit(playerId, underflow, "default"));
        verifyNoInteractions(economy);

        // Normal decimal amounts remain accepted
        assertTrue(provider.has(playerId, new BigDecimal("0.1"), "default"));
        assertTrue(provider.withdraw(playerId, new BigDecimal("0.1"), "default"));
        assertTrue(provider.deposit(playerId, new BigDecimal("0.1"), "default"));
        assertTrue(provider.has(playerId, new BigDecimal("12.50"), "default"));
        assertTrue(provider.withdraw(playerId, new BigDecimal("12.50"), "default"));
        assertTrue(provider.deposit(playerId, new BigDecimal("12.50"), "default"));
    }
}
