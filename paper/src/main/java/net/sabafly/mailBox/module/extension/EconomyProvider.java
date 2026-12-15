package net.sabafly.mailBox.module.extension;

import net.sabafly.mailbox.api.attachment.CurrencyId;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;

import java.text.DecimalFormat;
import java.util.Locale;
import java.util.Set;

/**
 * Namespaced economy provider abstraction.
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
        public String format(double amount, String currency) {
            return new DecimalFormat("#.##").format(amount);
        }

        @Override
        public boolean has(Player player, double amount, String currency) {
            return false;
        }

        @Override
        public boolean withdraw(Player player, double amount, String currency) {
            return false;
        }

        @Override
        public boolean deposit(Player player, double amount, String currency) {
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
     * @return {@code true} if {@code currency} is supported within this provider's namespace
     */
    default boolean supportsCurrency(String currency) {
        return currencies().contains(currency.toLowerCase(Locale.ROOT));
    }

    default CurrencyId defaultCurrencyId() {
        return new CurrencyId(namespace(), defaultCurrency());
    }

    String currencyNamePlural(String currency);

    String format(double amount, String currency);

    boolean has(Player player, double amount, String currency);

    boolean withdraw(Player player, double amount, String currency);

    boolean deposit(Player player, double amount, String currency);

    default String currencyNamePlural() {
        return currencyNamePlural(defaultCurrency());
    }

    default String format(double amount) {
        return format(amount, defaultCurrency());
    }

    default boolean has(Player player, double amount) {
        return has(player, amount, defaultCurrency());
    }

    default boolean withdraw(Player player, double amount) {
        return withdraw(player, amount, defaultCurrency());
    }

    default boolean deposit(Player player, double amount) {
        return deposit(player, amount, defaultCurrency());
    }
}
