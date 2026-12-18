package net.sabafly.mailbox.api.extension;

import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * Pairs a concrete {@link EconomyProvider} with the specific {@link CurrencyId}
 * it resolves so operations (including in-flight rollback/refund) always target
 * the exact provider and currency used originally.
 *
 * @param provider owning economy provider
 * @param id       resolved namespaced currency identifier
 */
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

    public boolean has(UUID playerId, BigDecimal amount) {
        return provider.has(playerId, amount, id.currency());
    }

    public boolean has(UUID playerId, @Nullable String worldName, BigDecimal amount) {
        return provider.has(playerId, worldName, amount, id.currency());
    }

    public boolean has(UUID playerId, double amount) {
        return has(playerId, BigDecimal.valueOf(amount));
    }

    public boolean withdraw(UUID playerId, BigDecimal amount) {
        return provider.withdraw(playerId, amount, id.currency());
    }

    public boolean withdraw(UUID playerId, @Nullable String worldName, BigDecimal amount) {
        return provider.withdraw(playerId, worldName, amount, id.currency());
    }

    public boolean withdraw(UUID playerId, double amount) {
        return withdraw(playerId, BigDecimal.valueOf(amount));
    }

    public boolean withdraw(UUID playerId, @Nullable String worldName, double amount) {
        return withdraw(playerId, worldName, BigDecimal.valueOf(amount));
    }

    public boolean deposit(UUID playerId, BigDecimal amount) {
        return provider.deposit(playerId, amount, id.currency());
    }

    public boolean deposit(UUID playerId, @Nullable String worldName, BigDecimal amount) {
        return provider.deposit(playerId, worldName, amount, id.currency());
    }

    public boolean deposit(UUID playerId, double amount) {
        return deposit(playerId, BigDecimal.valueOf(amount));
    }

    public boolean deposit(UUID playerId, @Nullable String worldName, double amount) {
        return deposit(playerId, worldName, BigDecimal.valueOf(amount));
    }
}
