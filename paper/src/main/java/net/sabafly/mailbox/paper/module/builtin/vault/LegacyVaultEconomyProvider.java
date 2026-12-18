package net.sabafly.mailbox.paper.module.builtin.vault;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.sabafly.mailbox.paper.module.extension.EconomyProvider;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Set;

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

    public LegacyVaultEconomyProvider(Economy economy) {
        this.economy = Objects.requireNonNull(economy, "economy");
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
    public boolean has(Player player, BigDecimal amount, String currency) {
        return has(player, null, amount, currency);
    }

    @Override
    public boolean has(Player player, @Nullable String worldName, BigDecimal amount, String currency) {
        double value = toFiniteNonNegative(amount);
        if (Double.isNaN(value)) {
            return false;
        }
        if (worldName != null && !worldName.isBlank()) {
            return economy.has(player, worldName, value);
        }
        return economy.has(player, value);
    }

    @Override
    public boolean withdraw(Player player, BigDecimal amount, String currency) {
        return withdraw(player, null, amount, currency);
    }

    @Override
    public boolean withdraw(Player player, @Nullable String worldName, BigDecimal amount, String currency) {
        double value = toFiniteNonNegative(amount);
        if (Double.isNaN(value)) {
            return false;
        }
        EconomyResponse response = (worldName != null && !worldName.isBlank())
                ? economy.withdrawPlayer(player, worldName, value)
                : economy.withdrawPlayer(player, value);
        return response != null && response.transactionSuccess();
    }

    @Override
    public boolean deposit(Player player, BigDecimal amount, String currency) {
        return deposit(player, null, amount, currency);
    }

    @Override
    public boolean deposit(Player player, @Nullable String worldName, BigDecimal amount, String currency) {
        double value = toFiniteNonNegative(amount);
        if (Double.isNaN(value)) {
            return false;
        }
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
