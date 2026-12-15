package net.sabafly.mailBox.module.builtin.vault;

import net.milkbowl.vault2.economy.Economy;
import net.milkbowl.vault2.economy.EconomyResponse;
import net.sabafly.mailBox.module.extension.EconomyProvider;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * {@link EconomyProvider} backed by VaultUnlocked's {@link Economy} (vault2)
 * service under the {@code vault} namespace.
 * <p>
 * When the underlying economy plugin advertises
 * {@link Economy#hasMultiCurrencySupport()}, all reported currencies are
 * exposed as {@code vault:<currency>}. Otherwise, only the default currency is
 * exposed.
 */
@NullMarked
public final class VaultEconomyProvider implements EconomyProvider {

    public static final String NAMESPACE = "vault";
    public static final String FALLBACK_DEFAULT_CURRENCY = "default";

    private final Economy economy;
    private final String pluginName;

    public VaultEconomyProvider(Economy economy, String pluginName) {
        this.economy = Objects.requireNonNull(economy, "economy");
        this.pluginName = Objects.requireNonNull(pluginName, "pluginName");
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
        return normalizeCurrencyKey(economy.getDefaultCurrency(pluginName));
    }

    @Override
    public Set<String> currencies() {
        if (!economy.hasMultiCurrencySupport()) {
            return Set.of(defaultCurrency());
        }
        Collection<String> raw = economy.currencies();
        if (raw == null || raw.isEmpty()) {
            return Set.of(defaultCurrency());
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String entry : raw) {
            if (entry != null && !entry.isBlank()) {
                normalized.add(normalizeCurrencyKey(entry));
            }
        }
        if (normalized.isEmpty()) {
            return Set.of(defaultCurrency());
        }
        return Collections.unmodifiableSet(normalized);
    }

    @Override
    public String currencyNamePlural(String currency) {
        if (!economy.hasMultiCurrencySupport() || currency.equalsIgnoreCase(defaultCurrency())) {
            String plural = economy.defaultCurrencyNamePlural(pluginName);
            return plural != null ? plural : "";
        }
        return resolveRawCurrency(currency);
    }

    @Override
    public String format(BigDecimal amount, String currency) {
        if (economy.hasMultiCurrencySupport()) {
            String formatted = economy.format(pluginName, amount, resolveRawCurrency(currency));
            return formatted != null ? formatted : amount.toPlainString();
        }
        String formatted = economy.format(pluginName, amount);
        return formatted != null ? formatted : amount.toPlainString();
    }

    @Override
    public boolean has(Player player, BigDecimal amount, String currency) {
        if (economy.hasMultiCurrencySupport()) {
            return economy.has(pluginName, player.getUniqueId(), worldName(player), resolveRawCurrency(currency), amount);
        }
        return economy.has(pluginName, player.getUniqueId(), amount);
    }

    @Override
    public boolean withdraw(Player player, BigDecimal amount, String currency) {
        EconomyResponse response = economy.hasMultiCurrencySupport()
                ? economy.withdraw(pluginName, player.getUniqueId(), worldName(player), resolveRawCurrency(currency), amount)
                : economy.withdraw(pluginName, player.getUniqueId(), amount);
        return response != null && response.transactionSuccess();
    }

    @Override
    public boolean deposit(Player player, BigDecimal amount, String currency) {
        EconomyResponse response = economy.hasMultiCurrencySupport()
                ? economy.deposit(pluginName, player.getUniqueId(), worldName(player), resolveRawCurrency(currency), amount)
                : economy.deposit(pluginName, player.getUniqueId(), amount);
        return response != null && response.transactionSuccess();
    }

    private String resolveRawCurrency(String currency) {
        Collection<String> raw = economy.currencies();
        if (raw != null) {
            for (String entry : raw) {
                if (entry != null && normalizeCurrencyKey(entry).equalsIgnoreCase(currency)) {
                    return entry;
                }
            }
        }
        String def = economy.getDefaultCurrency(pluginName);
        if (def != null && !def.isBlank() && normalizeCurrencyKey(def).equalsIgnoreCase(currency)) {
            return def;
        }
        return currency;
    }

    private static String worldName(Player player) {
        @Nullable World world = player.getWorld();
        return world != null ? world.getName() : "";
    }

    static String normalizeCurrencyKey(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return FALLBACK_DEFAULT_CURRENCY;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "_");
        return normalized.isEmpty() ? FALLBACK_DEFAULT_CURRENCY : normalized;
    }
}
