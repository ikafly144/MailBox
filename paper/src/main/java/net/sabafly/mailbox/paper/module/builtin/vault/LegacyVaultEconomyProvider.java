package net.sabafly.mailbox.paper.module.builtin.vault;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.sabafly.mailbox.api.extension.EconomyProvider;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Fallback {@link EconomyProvider} backed by legacy Vault's
 * {@link Economy} ({@code net.milkbowl.vault.economy.Economy}) service under
 * the {@code vault} namespace (can be registered alongside VaultUnlocked's {@code vault2} provider).
 */
@SuppressWarnings("deprecation")
@NullMarked
public final class LegacyVaultEconomyProvider implements EconomyProvider {

    public static final String NAMESPACE = "vault";
    public static final String DEFAULT_CURRENCY = VaultEconomyProvider.FALLBACK_DEFAULT_CURRENCY;

    private final Economy economy;
    private final Function<UUID, OfflinePlayer> offlinePlayerLookup;

    public LegacyVaultEconomyProvider(Economy economy) {
        this(economy, Bukkit::getOfflinePlayer);
    }

    public LegacyVaultEconomyProvider(Economy economy, Function<UUID, OfflinePlayer> offlinePlayerLookup) {
        this.economy = Objects.requireNonNull(economy, "economy");
        this.offlinePlayerLookup = Objects.requireNonNull(offlinePlayerLookup, "offlinePlayerLookup");
    }

    @Override
    public String namespace() {
        return NAMESPACE;
    }

    @Override
    public int priority() {
        return 0;
    }

    @Override
    public boolean isAvailable() {
        return economy.isEnabled();
    }

    @Override
    public String defaultCurrency() {
        return DEFAULT_CURRENCY;
    }

    @Override
    public Set<String> currencies() {
        return Set.of(DEFAULT_CURRENCY);
    }

    @Override
    public String currencyNamePlural(String currency) {
        String plural = economy.currencyNamePlural();
        return plural != null ? plural : "";
    }

    @Override
    public String format(BigDecimal amount, String currency) {
        double value = amount.doubleValue();
        if (!Double.isFinite(value)) {
            return amount.toPlainString();
        }
        String formatted = economy.format(value);
        return formatted != null ? formatted : amount.toPlainString();
    }

    @Override
    public boolean has(UUID playerId, BigDecimal amount, String currency) {
        return has(playerId, null, amount, currency);
    }

    @Override
    public boolean has(UUID playerId, @Nullable String worldName, BigDecimal amount, String currency) {
        double value = toFiniteNonNegative(amount);
        if (Double.isNaN(value)) {
            return false;
        }
        OfflinePlayer player = offlinePlayerLookup.apply(playerId);
        if (worldName != null && !worldName.isBlank()) {
            return economy.has(player, worldName, value);
        }
        return economy.has(player, value);
    }

    @Override
    public boolean withdraw(UUID playerId, BigDecimal amount, String currency) {
        return withdraw(playerId, null, amount, currency);
    }

    @Override
    public boolean withdraw(UUID playerId, @Nullable String worldName, BigDecimal amount, String currency) {
        double value = toFiniteNonNegative(amount);
        if (Double.isNaN(value)) {
            return false;
        }
        OfflinePlayer player = offlinePlayerLookup.apply(playerId);
        EconomyResponse response = (worldName != null && !worldName.isBlank())
                ? economy.withdrawPlayer(player, worldName, value)
                : economy.withdrawPlayer(player, value);
        return response != null && response.transactionSuccess();
    }

    @Override
    public boolean deposit(UUID playerId, BigDecimal amount, String currency) {
        return deposit(playerId, null, amount, currency);
    }

    @Override
    public boolean deposit(UUID playerId, @Nullable String worldName, BigDecimal amount, String currency) {
        double value = toFiniteNonNegative(amount);
        if (Double.isNaN(value)) {
            return false;
        }
        OfflinePlayer player = offlinePlayerLookup.apply(playerId);
        EconomyResponse response = (worldName != null && !worldName.isBlank())
                ? economy.depositPlayer(player, worldName, value)
                : economy.depositPlayer(player, value);
        return response != null && response.transactionSuccess();
    }

    private static double toFiniteNonNegative(BigDecimal amount) {
        if (amount.signum() < 0) {
            return Double.NaN;
        }
        double value = amount.doubleValue();
        if (!Double.isFinite(value)) {
            return Double.NaN;
        }
        return BigDecimal.valueOf(value).compareTo(amount) == 0 ? value : Double.NaN;
    }
}
