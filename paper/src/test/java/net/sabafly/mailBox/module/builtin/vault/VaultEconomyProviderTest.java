package net.sabafly.mailBox.module.builtin.vault;

import net.milkbowl.vault2.economy.Economy;
import net.milkbowl.vault2.economy.EconomyResponse;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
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

        var provider = new VaultEconomyProvider(economy, "MailBox");
        assertEquals("vault", provider.namespace());
        assertTrue(provider.isAvailable());
        assertEquals("coins", provider.defaultCurrency());
        assertEquals(Set.of("coins"), provider.currencies());
        assertEquals("Coins", provider.currencyNamePlural("coins"));
        assertEquals("$12.50", provider.format(new BigDecimal("12.50"), "coins"));
        assertTrue(provider.has(player, new BigDecimal("12.50"), "coins"));
        assertTrue(provider.withdraw(player, new BigDecimal("12.50"), "coins"));
        assertTrue(provider.deposit(player, new BigDecimal("12.50"), "coins"));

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

        var provider = new VaultEconomyProvider(economy, "MailBox");
        assertEquals("gold", provider.defaultCurrency());
        assertEquals(Set.of("gold", "gems"), provider.currencies());
        assertEquals("Gems", provider.currencyNamePlural("gems"));
        assertEquals("50 Gems", provider.format(new BigDecimal("50"), "gems"));
        assertTrue(provider.has(player, new BigDecimal("50"), "gems"));
        assertTrue(provider.withdraw(player, new BigDecimal("50"), "gems"));
        assertTrue(provider.deposit(player, new BigDecimal("50"), "gems"));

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

        var provider = new VaultEconomyProvider(economy, "MailBox");
        Set<String> keys = provider.currencies();
        assertEquals(4, keys.size(), "Colliding currencies must map to distinct keys");
        for (String key : keys) {
            assertDoesNotThrow(() -> new CurrencyId("vault", key));
        }

        String defKey = provider.defaultCurrency();
        assertTrue(keys.contains(defKey));
        assertTrue(provider.withdraw(player, "world_a", BigDecimal.TEN, defKey));
        verify(economy).withdraw("MailBox", uuid, "world_a", "Gold_Coins", BigDecimal.TEN);

        // Simulate player changing to world_b before refunding to original world_a
        when(world.getName()).thenReturn("world_b");
        assertTrue(provider.deposit(player, "world_a", BigDecimal.TEN, defKey));
        verify(economy).deposit("MailBox", uuid, "world_a", "Gold_Coins", BigDecimal.TEN);
    }
}
