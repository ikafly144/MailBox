package net.sabafly.mailbox.paper.module.builtin.vault;

import net.milkbowl.vault2.economy.Economy;
import net.milkbowl.vault2.economy.EconomyResponse;
import net.sabafly.mailbox.api.attachment.CurrencyId;
import net.sabafly.mailbox.api.extension.EconomyProvider;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * {@link EconomyProvider} backed by VaultUnlocked's {@link Economy} (vault2)
 * service under the {@code vault2} namespace.
 * <p>
 * When the underlying economy plugin advertises
 * {@link Economy#hasMultiCurrencySupport()}, all reported currencies are
 * exposed as {@code vault2:<currency>}. Otherwise, only the default currency is
 * exposed.
 * <p>
 * Raw Vault currency names are mapped to stable, {@link CurrencyId}-compliant
 * keys. Existing assignments are preserved across additions and restarts (and
 * persisted to disk when a mapping file is configured), and newly discovered
 * currencies are assigned deterministically independent of provider enumeration
 * order.
 */
@NullMarked
public final class VaultEconomyProvider implements EconomyProvider {

    private static final Logger LOGGER = LoggerFactory.getLogger(VaultEconomyProvider.class);

    public static final String NAMESPACE = "vault2";
    public static final String FALLBACK_DEFAULT_CURRENCY = "default";
    private static final int MAX_KEY_LENGTH = 64;
    private static final int HASH_HEX_LENGTH = 8;

    private final Economy economy;
    private final String pluginName;
    private final @Nullable Path mappingFile;
    private final Function<UUID, @Nullable String> playerWorldLookup;
    private final Object mappingLock = new Object();
    private final Map<String, String> persistedRawToKey = new LinkedHashMap<>();
    private final Map<String, String> persistedKeyToRaw = new LinkedHashMap<>();

    public VaultEconomyProvider(Economy economy, String pluginName) {
        this(economy, pluginName, null);
    }

    public VaultEconomyProvider(Economy economy, String pluginName, @Nullable Path mappingFile) {
        this(economy, pluginName, mappingFile, VaultEconomyProvider::lookupOnlineWorldName);
    }

    public VaultEconomyProvider(
            Economy economy,
            String pluginName,
            @Nullable Path mappingFile,
            Function<UUID, @Nullable String> playerWorldLookup) {
        this.economy = Objects.requireNonNull(economy, "economy");
        this.pluginName = Objects.requireNonNull(pluginName, "pluginName");
        this.mappingFile = mappingFile;
        this.playerWorldLookup = Objects.requireNonNull(playerWorldLookup, "playerWorldLookup");
        if (mappingFile != null) {
            loadPersistedMappings(mappingFile);
        }
    }

    @Override
    public String namespace() {
        return NAMESPACE;
    }

    @Override
    public int priority() {
        return 10;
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
    public Optional<CurrencyId> resolveDefaultCurrency() {
        if (!isAvailable()) {
            return Optional.empty();
        }
        CurrencyMapping mapping = buildCurrencyMapping();
        if (!mapping.defaultResolved()) {
            return Optional.empty();
        }
        return Optional.of(new CurrencyId(NAMESPACE, mapping.defaultKey()));
    }

    @Override
    public Set<String> currencies() {
        CurrencyMapping mapping = buildCurrencyMapping();
        if (!economy.hasMultiCurrencySupport()) {
            return mapping.defaultResolved() ? Set.of(mapping.defaultKey()) : Set.of();
        }
        if (mapping.listedKeys().isEmpty()) {
            return mapping.defaultResolved() ? Set.of(mapping.defaultKey()) : Set.of();
        }
        return mapping.listedKeys();
    }

    @Override
    public boolean supportsCurrency(String currency) {
        CurrencyMapping mapping = buildCurrencyMapping();
        String normalized = currency.trim().toLowerCase(Locale.ROOT);
        if (!economy.hasMultiCurrencySupport()) {
            return mapping.defaultResolved()
                    && mapping.defaultKey().equalsIgnoreCase(normalized);
        }
        return mapping.keyToRaw().containsKey(normalized);
    }

    @Override
    public String currencyNamePlural(String currency) {
        CurrencyMapping mapping = buildCurrencyMapping();
        if (!economy.hasMultiCurrencySupport()
                || (mapping.defaultResolved() && currency.equalsIgnoreCase(mapping.defaultKey()))) {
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
    public boolean has(UUID playerId, BigDecimal amount, String currency) {
        return has(playerId, null, amount, currency);
    }

    @Override
    public boolean has(UUID playerId, @Nullable String worldName, BigDecimal amount, String currency) {
        if (economy.hasMultiCurrencySupport()) {
            String world = resolveWorldName(playerId, worldName);
            return economy.has(pluginName, playerId, world, resolveRawCurrency(currency), amount);
        }
        return economy.has(pluginName, playerId, amount);
    }

    @Override
    public boolean withdraw(UUID playerId, BigDecimal amount, String currency) {
        return withdraw(playerId, null, amount, currency);
    }

    @Override
    public boolean withdraw(UUID playerId, @Nullable String worldName, BigDecimal amount, String currency) {
        EconomyResponse response = economy.hasMultiCurrencySupport()
                ? economy.withdraw(pluginName, playerId, resolveWorldName(playerId, worldName),
                        resolveRawCurrency(currency), amount)
                : economy.withdraw(pluginName, playerId, amount);
        return response != null && response.transactionSuccess();
    }

    @Override
    public boolean deposit(UUID playerId, BigDecimal amount, String currency) {
        return deposit(playerId, null, amount, currency);
    }

    @Override
    public boolean deposit(UUID playerId, @Nullable String worldName, BigDecimal amount, String currency) {
        EconomyResponse response = economy.hasMultiCurrencySupport()
                ? economy.deposit(pluginName, playerId, resolveWorldName(playerId, worldName),
                        resolveRawCurrency(currency), amount)
                : economy.deposit(pluginName, playerId, amount);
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

        synchronized (mappingLock) {
            List<String> newlyDiscovered = new ArrayList<>();
            for (String raw : allRaw) {
                if (!persistedRawToKey.containsKey(raw)) {
                    newlyDiscovered.add(raw);
                }
            }

            if (!newlyDiscovered.isEmpty()) {
                // Sort newly discovered raw names so initial assignment does not depend on
                // the underlying economy plugin's collection iteration order.
                Collections.sort(newlyDiscovered);
                Map<String, String> candidateRawToKey = new LinkedHashMap<>(persistedRawToKey);
                Map<String, String> candidateKeyToRaw = new LinkedHashMap<>(persistedKeyToRaw);
                for (String raw : newlyDiscovered) {
                    String base = normalizeCurrencyKey(raw);
                    String assignedKey = !candidateKeyToRaw.containsKey(base)
                            ? base
                            : disambiguateKey(base, raw, candidateKeyToRaw.keySet());
                    candidateRawToKey.put(raw, assignedKey);
                    candidateKeyToRaw.put(assignedKey, raw);
                }
                if (mappingFile == null || savePersistedMappings(mappingFile, candidateRawToKey)) {
                    persistedRawToKey.clear();
                    persistedRawToKey.putAll(candidateRawToKey);
                    persistedKeyToRaw.clear();
                    persistedKeyToRaw.putAll(candidateKeyToRaw);
                }
            }

            Set<String> listedKeys = new LinkedHashSet<>();
            for (String raw : listedRaw) {
                String key = persistedRawToKey.get(raw);
                if (key != null) {
                    listedKeys.add(key);
                }
            }
            String resolvedDefault = hasValidDefault ? persistedRawToKey.get(rawDefault) : null;
            boolean defaultResolved = !hasValidDefault || resolvedDefault != null;
            String defaultKey = resolvedDefault != null ? resolvedDefault : FALLBACK_DEFAULT_CURRENCY;

            return new CurrencyMapping(
                    defaultKey,
                    defaultResolved,
                    Collections.unmodifiableSet(listedKeys),
                    Map.copyOf(persistedKeyToRaw));
        }
    }

    private void loadPersistedMappings(Path file) {
        if (!Files.exists(file)) {
            return;
        }
        synchronized (mappingLock) {
            try {
                YamlConfigurationLoader loader = YamlConfigurationLoader.builder()
                        .path(file)
                        .nodeStyle(NodeStyle.BLOCK)
                        .build();
                CommentedConfigurationNode root = loader.load();
                CommentedConfigurationNode currenciesNode = root.node("currencies");
                if (currenciesNode.virtual() || !currenciesNode.isMap()) {
                    return;
                }
                for (Map.Entry<Object, CommentedConfigurationNode> entry : currenciesNode.childrenMap().entrySet()) {
                    String raw = String.valueOf(entry.getKey());
                    String key = entry.getValue().getString();
                    if (raw.isBlank() || key == null || key.isBlank()) {
                        continue;
                    }
                    String normalizedKey = key.trim().toLowerCase(Locale.ROOT);
                    if (!CurrencyId.CURRENCY_PATTERN.matcher(normalizedKey).matches()) {
                        LOGGER.warn("Ignoring invalid persisted Vault currency key '{}' for '{}'", key, raw);
                        continue;
                    }
                    if (persistedRawToKey.containsKey(raw) || persistedKeyToRaw.containsKey(normalizedKey)) {
                        LOGGER.warn("Ignoring duplicate persisted Vault currency mapping '{}' -> '{}'", raw, normalizedKey);
                        continue;
                    }
                    persistedRawToKey.put(raw, normalizedKey);
                    persistedKeyToRaw.put(normalizedKey, raw);
                }
            } catch (Exception e) {
                LOGGER.warn("Failed to load persisted Vault currency mappings from {}", file, e);
            }
        }
    }

    private boolean savePersistedMappings(Path file, Map<String, String> rawToKey) {
        try {
            Path parent = file.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tempFile = parent != null
                    ? Files.createTempFile(parent, "currencies-", ".yml.tmp")
                    : Files.createTempFile("currencies-", ".yml.tmp");
            try {
                YamlConfigurationLoader loader = YamlConfigurationLoader.builder()
                        .path(tempFile)
                        .nodeStyle(NodeStyle.BLOCK)
                        .build();
                CommentedConfigurationNode root = loader.createNode();
                CommentedConfigurationNode currenciesNode = root.node("currencies");
                for (Map.Entry<String, String> entry : rawToKey.entrySet()) {
                    currenciesNode.node(entry.getKey()).set(entry.getValue());
                }
                loader.save(root);
                try {
                    Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING);
                }
                return true;
            } finally {
                Files.deleteIfExists(tempFile);
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to persist Vault currency mappings to {}", file, e);
            return false;
        }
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

    private String resolveWorldName(UUID playerId, @Nullable String explicitWorld) {
        if (explicitWorld != null) {
            return explicitWorld;
        }
        String world = playerWorldLookup.apply(playerId);
        return world != null ? world : "";
    }

    private static @Nullable String lookupOnlineWorldName(UUID playerId) {
        Player player = Bukkit.getPlayer(playerId);
        if (player == null) {
            return null;
        }
        @Nullable World world = player.getWorld();
        return world != null ? world.getName() : null;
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
            boolean defaultResolved,
            Set<String> listedKeys,
            Map<String, String> keyToRaw) {
    }
}
