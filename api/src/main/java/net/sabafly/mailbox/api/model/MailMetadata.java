package net.sabafly.mailbox.api.model;

import com.google.common.base.Preconditions;
import net.kyori.adventure.key.Key;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable namespaced key-value metadata attached to a mail or mail template.
 *
 * <p>Keys are normalized to canonical Adventure {@link Key} instances (which are
 * compatible with Bukkit {@code NamespacedKey}) and bounded to {@value #MAX_KEY_LENGTH}
 * characters in {@code namespace:value} form.
 */
public final class MailMetadata {

    /**
     * Maximum length of a formatted metadata key ({@code namespace:value}).
     */
    public static final int MAX_KEY_LENGTH = 255;

    private static final MailMetadata EMPTY = new MailMetadata(Map.of());

    private final Map<Key, String> entries;

    private MailMetadata(Map<Key, String> entries) {
        if (entries.isEmpty()) {
            this.entries = Collections.emptyMap();
        } else {
            this.entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
        }
    }

    /**
     * Returns an empty metadata container.
     *
     * @return empty metadata instance
     */
    public static MailMetadata empty() {
        return EMPTY;
    }

    /**
     * Creates a metadata container containing a single entry.
     *
     * @param key   metadata key
     * @param value metadata string value
     * @return immutable metadata instance
     */
    public static MailMetadata of(Key key, String value) {
        return builder().put(key, value).build();
    }

    /**
     * Creates a metadata container copied from the given map.
     *
     * @param entries metadata key-value pairs
     * @return immutable metadata instance
     */
    public static MailMetadata of(Map<Key, String> entries) {
        Objects.requireNonNull(entries, "entries");
        if (entries.isEmpty()) {
            return EMPTY;
        }
        return builder().putAll(entries).build();
    }

    /**
     * Creates a new empty metadata builder.
     *
     * @return new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Normalizes an Adventure {@link Key} (or Bukkit {@code NamespacedKey}) to
     * a canonical {@link Key} and validates its formatted length.
     *
     * @param key key to normalize
     * @return canonical normalized key
     */
    @SuppressWarnings("PatternValidation")
    public static Key normalizeKey(Key key) {
        Objects.requireNonNull(key, "key");
        Key normalized = Key.key(key.namespace(), key.value());
        String formatted = normalized.asString();
        Preconditions.checkArgument(
                formatted.length() <= MAX_KEY_LENGTH,
                "Metadata key length must be <= %s characters: %s",
                MAX_KEY_LENGTH,
                formatted);
        return normalized;
    }

    /**
     * @return unmodifiable view of all metadata entries
     */
    public Map<Key, String> asMap() {
        return entries;
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public int size() {
        return entries.size();
    }

    /**
     * @return unmodifiable set of keys present in this metadata
     */
    public Set<Key> keys() {
        return entries.keySet();
    }

    public boolean containsKey(Key key) {
        return entries.containsKey(normalizeKey(key));
    }

    public Optional<String> getString(Key key) {
        return Optional.ofNullable(entries.get(normalizeKey(key)));
    }

    public OptionalInt getInt(Key key) {
        Optional<String> raw = getString(key);
        if (raw.isEmpty()) {
            return OptionalInt.empty();
        }
        try {
            return OptionalInt.of(Integer.parseInt(raw.get()));
        } catch (NumberFormatException ignored) {
            return OptionalInt.empty();
        }
    }

    public OptionalLong getLong(Key key) {
        Optional<String> raw = getString(key);
        if (raw.isEmpty()) {
            return OptionalLong.empty();
        }
        try {
            return OptionalLong.of(Long.parseLong(raw.get()));
        } catch (NumberFormatException ignored) {
            return OptionalLong.empty();
        }
    }

    public OptionalDouble getDouble(Key key) {
        Optional<String> raw = getString(key);
        if (raw.isEmpty()) {
            return OptionalDouble.empty();
        }
        try {
            double parsed = Double.parseDouble(raw.get());
            return Double.isFinite(parsed) ? OptionalDouble.of(parsed) : OptionalDouble.empty();
        } catch (NumberFormatException ignored) {
            return OptionalDouble.empty();
        }
    }

    public Optional<Boolean> getBoolean(Key key) {
        Optional<String> raw = getString(key);
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        String value = raw.get();
        if ("true".equalsIgnoreCase(value)) {
            return Optional.of(Boolean.TRUE);
        }
        if ("false".equalsIgnoreCase(value)) {
            return Optional.of(Boolean.FALSE);
        }
        return Optional.empty();
    }

    public Optional<UUID> getUuid(Key key) {
        Optional<String> raw = getString(key);
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(raw.get()));
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }

    public boolean matches(Key key, String expectedValue) {
        Objects.requireNonNull(expectedValue, "expectedValue");
        return Objects.equals(entries.get(normalizeKey(key)), expectedValue);
    }

    /**
     * Returns an unmodifiable map of entries belonging to the given namespace.
     *
     * @param namespace namespace string to filter by
     * @return unmodifiable map of matching entries
     */
    public Map<Key, String> byNamespace(String namespace) {
        Objects.requireNonNull(namespace, "namespace");
        Map<Key, String> filtered = new LinkedHashMap<>();
        for (Map.Entry<Key, String> entry : entries.entrySet()) {
            if (namespace.equals(entry.getKey().namespace())) {
                filtered.put(entry.getKey(), entry.getValue());
            }
        }
        return filtered.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(filtered);
    }

    /**
     * Creates a mutable builder initialized with a copy of this metadata.
     *
     * @return pre-populated builder
     */
    public Builder toBuilder() {
        return new Builder().putAll(this);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof MailMetadata that)) {
            return false;
        }
        return entries.equals(that.entries);
    }

    @Override
    public int hashCode() {
        return entries.hashCode();
    }

    @Override
    public String toString() {
        return "MailMetadata" + entries;
    }

    /**
     * Mutable builder for constructing {@link MailMetadata} instances.
     */
    public static final class Builder {

        private final Map<Key, String> entries = new LinkedHashMap<>();

        private Builder() {
        }

        public Builder put(Key key, String value) {
            Key normalized = normalizeKey(key);
            Objects.requireNonNull(value, "value");
            entries.put(normalized, value);
            return this;
        }

        public Builder put(Key key, int value) {
            return put(key, String.valueOf(value));
        }

        public Builder put(Key key, long value) {
            return put(key, String.valueOf(value));
        }

        public Builder put(Key key, double value) {
            Preconditions.checkArgument(Double.isFinite(value), "Metadata double value must be finite: " + value);
            return put(key, String.valueOf(value));
        }

        public Builder put(Key key, boolean value) {
            return put(key, String.valueOf(value));
        }

        public Builder put(Key key, UUID value) {
            Objects.requireNonNull(value, "value");
            return put(key, value.toString());
        }

        public Builder putAll(Map<Key, String> entries) {
            Objects.requireNonNull(entries, "entries");
            for (Map.Entry<Key, String> entry : entries.entrySet()) {
                put(entry.getKey(), entry.getValue());
            }
            return this;
        }

        public Builder putAll(MailMetadata metadata) {
            Objects.requireNonNull(metadata, "metadata");
            entries.putAll(metadata.asMap());
            return this;
        }

        public Builder remove(Key key) {
            entries.remove(normalizeKey(key));
            return this;
        }

        public Builder removeNamespace(String namespace) {
            Objects.requireNonNull(namespace, "namespace");
            entries.keySet().removeIf(k -> namespace.equals(k.namespace()));
            return this;
        }

        public Builder clear() {
            entries.clear();
            return this;
        }

        public MailMetadata build() {
            return entries.isEmpty() ? EMPTY : new MailMetadata(entries);
        }
    }
}
