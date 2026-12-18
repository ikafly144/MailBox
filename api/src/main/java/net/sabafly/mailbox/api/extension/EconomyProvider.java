package net.sabafly.mailbox.api.extension;

import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Platform-independent, namespaced economy provider abstraction using
 * {@link BigDecimal} amounts.
 *
 * <p>Each provider owns a single {@link #namespace()} (for example {@code "vault"}
 * or {@code "coinsengine"}) and may expose one or more currency keys within
 * that namespace.</p>
 */
public interface EconomyProvider {

    /**
     * Unavailable fallback provider that rejects all economy operations.
     */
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
        public boolean has(UUID playerId, BigDecimal amount, String currency) {
            return false;
        }

        @Override
        public boolean withdraw(UUID playerId, BigDecimal amount, String currency) {
            return false;
        }

        @Override
        public boolean deposit(UUID playerId, BigDecimal amount, String currency) {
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
     * Checks whether this provider supports the given currency key.
     *
     * @param currency currency key within {@link #namespace()}
     * @return {@code true} if supported
     */
    default boolean supportsCurrency(String currency) {
        String normalized = currency.toLowerCase(Locale.ROOT);
        return currencies().stream().anyMatch(c -> c.equalsIgnoreCase(normalized));
    }

    /**
     * @return {@link CurrencyId} for {@link #defaultCurrency()}
     */
    default CurrencyId defaultCurrencyId() {
        return new CurrencyId(namespace(), defaultCurrency());
    }

    /**
     * Resolves this provider's default currency ID, or {@link Optional#empty()}
     * when unavailable or not safely resolvable.
     *
     * @return optional resolved default currency ID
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

    /**
     * Returns the plural display name of the given currency.
     *
     * @param currency currency key
     * @return plural currency name
     */
    String currencyNamePlural(String currency);

    /**
     * Formats an amount in the given currency for display.
     *
     * @param amount   monetary amount
     * @param currency currency key
     * @return formatted display string
     */
    String format(BigDecimal amount, String currency);

    /**
     * Checks whether the player holds at least {@code amount} in {@code currency}.
     *
     * @param playerId player UUID
     * @param amount   amount to check
     * @param currency currency key
     * @return {@code true} if balance is sufficient
     */
    boolean has(UUID playerId, BigDecimal amount, String currency);

    /**
     * Withdraws {@code amount} in {@code currency} from the player's account.
     *
     * @param playerId player UUID
     * @param amount   amount to withdraw
     * @param currency currency key
     * @return {@code true} if the withdrawal succeeded
     */
    boolean withdraw(UUID playerId, BigDecimal amount, String currency);

    /**
     * Deposits {@code amount} in {@code currency} into the player's account.
     *
     * @param playerId player UUID
     * @param amount   amount to deposit
     * @param currency currency key
     * @return {@code true} if the deposit succeeded
     */
    boolean deposit(UUID playerId, BigDecimal amount, String currency);

    /**
     * World-aware balance check.
     *
     * @param playerId  player UUID
     * @param worldName optional world name
     * @param amount    amount to check
     * @param currency  currency key
     * @return {@code true} if balance is sufficient
     */
    default boolean has(UUID playerId, @Nullable String worldName, BigDecimal amount, String currency) {
        return has(playerId, amount, currency);
    }

    /**
     * World-aware withdrawal.
     *
     * @param playerId  player UUID
     * @param worldName optional world name
     * @param amount    amount to withdraw
     * @param currency  currency key
     * @return {@code true} if the withdrawal succeeded
     */
    default boolean withdraw(UUID playerId, @Nullable String worldName, BigDecimal amount, String currency) {
        return withdraw(playerId, amount, currency);
    }

    /**
     * World-aware deposit (used e.g. for refunds to the original withdrawal world).
     *
     * @param playerId  player UUID
     * @param worldName optional world name
     * @param amount    amount to deposit
     * @param currency  currency key
     * @return {@code true} if the deposit succeeded
     */
    default boolean deposit(UUID playerId, @Nullable String worldName, BigDecimal amount, String currency) {
        return deposit(playerId, amount, currency);
    }

    /**
     * @return plural display name for {@link #defaultCurrency()}
     */
    default String currencyNamePlural() {
        return currencyNamePlural(defaultCurrency());
    }

    /**
     * Formats an amount in {@link #defaultCurrency()}.
     *
     * @param amount monetary amount
     * @return formatted string
     */
    default String format(BigDecimal amount) {
        return format(amount, defaultCurrency());
    }

    /**
     * Checks balance in {@link #defaultCurrency()}.
     *
     * @param playerId player UUID
     * @param amount   amount to check
     * @return {@code true} if sufficient
     */
    default boolean has(UUID playerId, BigDecimal amount) {
        return has(playerId, amount, defaultCurrency());
    }

    /**
     * Withdraws from {@link #defaultCurrency()}.
     *
     * @param playerId player UUID
     * @param amount   amount to withdraw
     * @return {@code true} if succeeded
     */
    default boolean withdraw(UUID playerId, BigDecimal amount) {
        return withdraw(playerId, amount, defaultCurrency());
    }

    /**
     * Deposits into {@link #defaultCurrency()}.
     *
     * @param playerId player UUID
     * @param amount   amount to deposit
     * @return {@code true} if succeeded
     */
    default boolean deposit(UUID playerId, BigDecimal amount) {
        return deposit(playerId, amount, defaultCurrency());
    }
}
