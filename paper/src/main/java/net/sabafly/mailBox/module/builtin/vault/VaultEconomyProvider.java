package net.sabafly.mailBox.module.builtin.vault;

import net.milkbowl.vault2.economy.Economy;
import net.milkbowl.vault2.economy.EconomyResponse;
import net.sabafly.mailBox.module.extension.EconomyProvider;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
    private static final int MAX_KEY_LENGTH = 64;
    private static final int HASH_HEX_LENGTH = 8;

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
        CurrencyMapping mapping = buildCurrencyMapping();
        return mapping.defaultKey();
    }

    @Override
    public Set<String> currencies() {
        if (!economy.hasMultiCurrencySupport()) {
            return Set.of(defaultCurrency());
        }
        CurrencyMapping mapping = buildCurrencyMapping();
        if (mapping.listedKeys().isEmpty()) {
            return Set.of(mapping.defaultKey());
        }
        return mapping.listedKeys();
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
        return has(player, null, amount, currency);
    }

    @Override
    public boolean has(Player player, @Nullable String worldName, BigDecimal amount, String currency) {
        if (economy.hasMultiCurrencySupport()) {
            String world = resolveWorldName(player, worldName);
            return economy.has(pluginName, player.getUniqueId(), world, resolveRawCurrency(currency), amount);
        }
        return economy.has(pluginName, player.getUniqueId(), amount);
    }

    @Override
    public boolean withdraw(Player player, BigDecimal amount, String currency) {
        return withdraw(player, null, amount, currency);
    }

    @Override
    public boolean withdraw(Player player, @Nullable String worldName, BigDecimal amount, String currency) {
        EconomyResponse response = economy.hasMultiCurrencySupport()
                ? economy.withdraw(pluginName, player.getUniqueId(), resolveWorldName(player, worldName),
                        resolveRawCurrency(currency), amount)
                : economy.withdraw(pluginName, player.getUniqueId(), amount);
        return response != null && response.transactionSuccess();
    }

    @Override
    public boolean deposit(Player player, BigDecimal amount, String currency) {
        return deposit(player, null, amount, currency);
    }

    @Override
    public boolean deposit(Player player, @Nullable String worldName, BigDecimal amount, String currency) {
        EconomyResponse response = economy.hasMultiCurrencySupport()
                ? economy.deposit(pluginName, player.getUniqueId(), resolveWorldName(player, worldName),
                        resolveRawCurrency(currency), amount)
                : economy.deposit(pluginName, player.getUniqueId(), amount);
        return response != null && response.transactionSuccess();
    }

    private String resolveRawCurrency(String currency) {
        CurrencyMapping mapping = buildCurrencyMapping();
        String normalized = currency.trim().toLowerCase(Locale.ROOT);
        String raw = mapping.keyToRaw().get(normalized);
        return raw != null ? raw : currency;
    }

    private CurrencyMapping buildCurrencyMapping() {
        Set<String> listedRaw = new LinkedHashSet<>();
        if (economy.hasMultiCurrencySupport()) {
            Collection<String> raw = economy.currencies();
            if (raw != null) {
                for (String entry : raw) {
                    if (entry != null && !entry.isBlank()) {
                        listedRaw.add(entry);
                    }
                }
            }
        }
        String rawDefault = economy.getDefaultCurrency(pluginName);
        boolean hasValidDefault = rawDefault != null && !rawDefault.isBlank();

        Set<String> allRaw = new LinkedHashSet<>(listedRaw);
        if (hasValidDefault) {
            allRaw.add(rawDefault);
        }

        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (String raw : allRaw) {
            String base = normalizeCurrencyKey(raw);
            groups.computeIfAbsent(base, _ -> new ArrayList<>()).add(raw);
        }

        Map<String, String> keyToRaw = new LinkedHashMap<>();
        Map<String, String> rawToKey = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : groups.entrySet()) {
            String base = entry.getKey();
            List<String> members = entry.getValue();
            if (members.size() == 1 && !keyToRaw.containsKey(base)) {
                String raw = members.getFirst();
                keyToRaw.put(base, raw);
                rawToKey.put(raw, base);
            } else {
                for (String raw : members) {
                    String uniqueKey = disambiguateKey(base, raw, keyToRaw.keySet());
                    keyToRaw.put(uniqueKey, raw);
                    rawToKey.put(raw, uniqueKey);
                }
            }
        }

        Set<String> listedKeys = new LinkedHashSet<>();
        for (String raw : listedRaw) {
            String key = rawToKey.get(raw);
            if (key != null) {
                listedKeys.add(key);
            }
        }
        String defaultKey = hasValidDefault
                ? rawToKey.getOrDefault(rawDefault, FALLBACK_DEFAULT_CURRENCY)
                : FALLBACK_DEFAULT_CURRENCY;

        return new CurrencyMapping(
                defaultKey,
                Collections.unmodifiableSet(listedKeys),
                Collections.unmodifiableMap(keyToRaw));
    }

    private static String disambiguateKey(String base, String raw, Set<String> usedKeys) {
        String hash = shortHash(raw);
        String candidate = appendSuffixWithinLimit(base, "_" + hash);
        if (!usedKeys.contains(candidate)) {
            return candidate;
        }
        int counter = 2;
        while (true) {
            String indexed = appendSuffixWithinLimit(base, "_" + hash + "_" + counter);
            if (!usedKeys.contains(indexed)) {
                return indexed;
            }
            counter++;
        }
    }

    private static String appendSuffixWithinLimit(String base, String suffix) {
        int maxPrefixLen = Math.max(1, MAX_KEY_LENGTH - suffix.length());
        String prefix = base.length() > maxPrefixLen ? base.substring(0, maxPrefixLen) : base;
        return prefix + suffix;
    }

    private static String resolveWorldName(Player player, @Nullable String explicitWorld) {
        if (explicitWorld != null) {
            return explicitWorld;
        }
        @Nullable World world = player.getWorld();
        return world != null ? world.getName() : "";
    }

    /**
     * Normalizes a raw currency name into a key that always satisfies
     * {@link net.sabafly.mailbox.api.attachment.CurrencyId#CURRENCY_PATTERN}
     * ({@code [a-z0-9][a-z0-9_./-]{0,63}}).
     */
    static String normalizeCurrencyKey(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return FALLBACK_DEFAULT_CURRENCY;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "_");
        if (normalized.isEmpty()) {
            return FALLBACK_DEFAULT_CURRENCY;
        }
        char first = normalized.charAt(0);
        if (!((first >= 'a' && first <= 'z') || (first >= '0' && first <= '9'))) {
            normalized = "c_" + normalized;
        }
        if (normalized.length() > MAX_KEY_LENGTH) {
            normalized = appendSuffixWithinLimit(normalized, "_" + shortHash(raw));
        }
        return normalized;
    }

    private static String shortHash(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(HASH_HEX_LENGTH);
            for (int i = 0; i < HASH_HEX_LENGTH / 2; i++) {
                sb.append(String.format("%02x", digest[i] & 0xFF));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private record CurrencyMapping(
            String defaultKey,
            Set<String> listedKeys,
            Map<String, String> keyToRaw) {
    }
}
