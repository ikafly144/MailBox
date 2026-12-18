package net.sabafly.mailbox.paper.module.extension;

import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Pairs a concrete {@link EconomyProvider} with the specific {@link CurrencyId}
 * it resolves so operations (including in-flight rollback/refund) always target
 * the exact provider and currency used originally.
 */
@NullMarked
public record ResolvedCurrency(EconomyProvider provider, CurrencyId id) {

    public ResolvedCurrency {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(id, "id");
    }

    public String currencyNamePlural() {
        return provider.currencyNamePlural(id.currency());
    }

    public String format(BigDecimal amount) {
        return provider.format(amount, id.currency());
    }

    public String format(double amount) {
        return format(BigDecimal.valueOf(amount));
    }

    public boolean has(Player player, BigDecimal amount) {
        return provider.has(player, amount, id.currency());
    }

    public boolean has(Player player, @Nullable String worldName, BigDecimal amount) {
        return provider.has(player, worldName, amount, id.currency());
    }

    public boolean has(Player player, double amount) {
        return has(player, BigDecimal.valueOf(amount));
    }

    public boolean withdraw(Player player, BigDecimal amount) {
        return provider.withdraw(player, amount, id.currency());
    }

    public boolean withdraw(Player player, @Nullable String worldName, BigDecimal amount) {
        return provider.withdraw(player, worldName, amount, id.currency());
    }

    public boolean withdraw(Player player, double amount) {
        return withdraw(player, BigDecimal.valueOf(amount));
    }

    public boolean withdraw(Player player, @Nullable String worldName, double amount) {
        return withdraw(player, worldName, BigDecimal.valueOf(amount));
    }

    public boolean deposit(Player player, BigDecimal amount) {
        return provider.deposit(player, amount, id.currency());
    }

    public boolean deposit(Player player, @Nullable String worldName, BigDecimal amount) {
        return provider.deposit(player, worldName, amount, id.currency());
    }

    public boolean deposit(Player player, double amount) {
        return deposit(player, BigDecimal.valueOf(amount));
    }

    public boolean deposit(Player player, @Nullable String worldName, double amount) {
        return deposit(player, worldName, BigDecimal.valueOf(amount));
    }
}
