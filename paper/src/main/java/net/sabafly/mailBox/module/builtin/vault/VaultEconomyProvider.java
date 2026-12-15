package net.sabafly.mailBox.module.builtin.vault;

import net.milkbowl.vault.economy.Economy;
import net.sabafly.mailBox.module.extension.EconomyProvider;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Set;

/**
 * {@link EconomyProvider} backed by Vault's {@link Economy} service under the
 * {@code vault} namespace ({@code vault:default}).
 */
@NullMarked
public final class VaultEconomyProvider implements EconomyProvider {

    public static final String NAMESPACE = "vault";
    public static final String DEFAULT_CURRENCY = "default";

    private final Economy economy;

    public VaultEconomyProvider(Economy economy) {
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
        return true;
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
        return economy.currencyNamePlural();
    }

    @Override
    public String format(BigDecimal amount, String currency) {
        return economy.format(amount.doubleValue());
    }

    @Override
    public boolean has(Player player, BigDecimal amount, String currency) {
        return economy.has(player, amount.doubleValue());
    }

    @Override
    public boolean withdraw(Player player, BigDecimal amount, String currency) {
        return economy.withdrawPlayer(player, amount.doubleValue()).transactionSuccess();
    }

    @Override
    public boolean deposit(Player player, BigDecimal amount, String currency) {
        return economy.depositPlayer(player, amount.doubleValue()).transactionSuccess();
    }
}
