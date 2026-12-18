package net.sabafly.mailbox.paper.module.extension;

import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Namespaced economy provider abstraction using {@link BigDecimal} amounts.
 * <p>
 * Each provider owns a single {@link #namespace()} (for example {@code "vault"}
 * or {@code "coinsengine"}) and may expose one or more currency keys within
 * that namespace.
 */
@NullMarked
public interface EconomyProvider {

    EconomyProvider NO_OP = new EconomyProvider() {
        @Override
        public String namespace() {
            return "none";
        }

        @Override
        public int priority() {
            return Integer.MIN_VALUE;
        }

        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public String defaultCurrency() {
            return "default";
        }

        @Override
        public Set<String> currencies() {
            return Set.of();
        }

        @Override
        public String currencyNamePlural(String currency) {
            return "";
        }

        @Override
        public String format(BigDecimal amount, String currency) {
            return new DecimalFormat("#.##").format(amount);
        }

        @Override
        public boolean has(Player player, BigDecimal amount, String currency) {
            return false;
        }

        @Override
        public boolean withdraw(Player player, BigDecimal amount, String currency) {
            return false;
        }

        @Override
        public boolean deposit(Player player, BigDecimal amount, String currency) {
            return false;
        }
    };

    /**
     * @return lowercase namespace owned by this provider (e.g. {@code "vault"})
     */
    String namespace();

    /**
     * @return priority used when selecting the default provider or resolving
     *         ties within the same namespace (higher wins)
     */
    default int priority() {
        return 0;
    }

    /**
     * @return {@code true} if the underlying economy backend is currently usable
     */
    boolean isAvailable();

    /**
     * @return default currency key within {@link #namespace()} (e.g. {@code "default"})
     */
    String defaultCurrency();

    /**
     * @return all currency keys provided under {@link #namespace()}
     */
    Set<String> currencies();

    /**
     * @return whether this provider supports the given currency key
     */
    default boolean supportsCurrency(String currency) {
        String normalized = currency.toLowerCase(Locale.ROOT);
        return currencies().stream().anyMatch(c -> c.equalsIgnoreCase(normalized));
    }

    default CurrencyId defaultCurrencyId() {
        return new CurrencyId(namespace(), defaultCurrency());
    }

    /**
     * Resolves the provider's default currency ID, or {@link Optional#empty()}
     * if the provider is unavailable or its default currency cannot currently
     * be resolved safely (for example, when persisting a new currency mapping
     * failed).
     */
    default Optional<CurrencyId> resolveDefaultCurrency() {
        if (!isAvailable()) {
            return Optional.empty();
        }
        String def = defaultCurrency();
        if (def == null || def.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new CurrencyId(namespace(), def));
    }

    String currencyNamePlural(String currency);

    String format(BigDecimal amount, String currency);

    boolean has(Player player, BigDecimal amount, String currency);

    boolean withdraw(Player player, BigDecimal amount, String currency);

    boolean deposit(Player player, BigDecimal amount, String currency);

    /**
     * World-aware balance check. Providers with per-world balances should
     * override this method to honor {@code worldName} when non-null.
     */
    default boolean has(Player player, @Nullable String worldName, BigDecimal amount, String currency) {
        return has(player, amount, currency);
    }

    /**
     * World-aware withdrawal. Providers with per-world balances should override
     * this method to honor {@code worldName} when non-null.
     */
    default boolean withdraw(Player player, @Nullable String worldName, BigDecimal amount, String currency) {
        return withdraw(player, amount, currency);
    }

    /**
     * World-aware deposit (used e.g. for refunds to the original withdrawal
     * world). Providers with per-world balances should override this method to
     * honor {@code worldName} when non-null.
     */
    default boolean deposit(Player player, @Nullable String worldName, BigDecimal amount, String currency) {
        return deposit(player, amount, currency);
    }

    // Convenience methods targeting defaultCurrency()
    default String currencyNamePlural() {
        return currencyNamePlural(defaultCurrency());
    }

    default String format(BigDecimal amount) {
        return format(amount, defaultCurrency());
    }

    default boolean has(Player player, BigDecimal amount) {
        return has(player, amount, defaultCurrency());
    }

    default boolean withdraw(Player player, BigDecimal amount) {
        return withdraw(player, amount, defaultCurrency());
    }

    default boolean deposit(Player player, BigDecimal amount) {
        return deposit(player, amount, defaultCurrency());
    }
}
