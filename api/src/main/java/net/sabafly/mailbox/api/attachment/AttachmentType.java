package net.sabafly.mailbox.api.attachment;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.key.Keyed;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Extensible identifier for an {@link Attachment} payload type.
 * <p>
 * Built-in types use the {@code mailbox} namespace ({@link #ITEM},
 * {@link #CURRENCY}, {@link #COMMAND}, {@link #MESSAGE}). Modules may define
 * custom types using their own namespace (e.g. {@code mymodule:voucher}).
 */
public final class AttachmentType implements Keyed {

    public static final String BUILTIN_NAMESPACE = "mailbox";
    public static final int MAX_STRING_LENGTH = 255;

    public static final AttachmentType ITEM = new AttachmentType(Key.key(BUILTIN_NAMESPACE, "item"));
    public static final AttachmentType CURRENCY = new AttachmentType(Key.key(BUILTIN_NAMESPACE, "currency"));
    public static final AttachmentType COMMAND = new AttachmentType(Key.key(BUILTIN_NAMESPACE, "command"));
    public static final AttachmentType MESSAGE = new AttachmentType(Key.key(BUILTIN_NAMESPACE, "message"));

    private static final Map<Key, AttachmentType> BUILTINS = Map.of(
            ITEM.key, ITEM,
            CURRENCY.key, CURRENCY,
            COMMAND.key, COMMAND,
            MESSAGE.key, MESSAGE
    );

    private final Key key;

    private AttachmentType(Key key) {
        this.key = Objects.requireNonNull(key, "key");
        if (key.asString().length() > MAX_STRING_LENGTH) {
            throw new IllegalArgumentException(
                    "AttachmentType key exceeds maximum length of " + MAX_STRING_LENGTH + ": " + key.asString());
        }
    }

    /**
     * Returns an {@link AttachmentType} for the given Adventure {@link Key}.
     */
    public static AttachmentType of(Key key) {
        Objects.requireNonNull(key, "key");
        AttachmentType builtin = BUILTINS.get(key);
        return builtin != null ? builtin : new AttachmentType(key);
    }

    /**
     * Returns an {@link AttachmentType} for the given namespace and value.
     */
    @SuppressWarnings("PatternValidation")
    public static AttachmentType of(String namespace, String value) {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(value, "value");
        return of(Key.key(namespace, value));
    }

    /**
     * Parses a string into an {@link AttachmentType}, accepting both namespaced
     * keys (e.g. {@code mailbox:item}) and legacy enum names
     * ({@code ITEM}, {@code CURRENCY}, {@code VAULT_VALUE}, {@code COMMAND},
     * {@code MESSAGE}).
     */
    @SuppressWarnings("PatternValidation")
    public static AttachmentType parse(String raw) {
        Objects.requireNonNull(raw, "raw");
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("AttachmentType must not be blank");
        }
        return switch (trimmed.toUpperCase(Locale.ROOT)) {
            case "ITEM" -> ITEM;
            case "CURRENCY", "VAULT_VALUE" -> CURRENCY;
            case "COMMAND" -> COMMAND;
            case "MESSAGE" -> MESSAGE;
            default -> {
                if (!Key.parseable(trimmed)) {
                    throw new IllegalArgumentException("Invalid AttachmentType key: '" + raw + "'");
                }
                yield of(Key.key(trimmed));
            }
        };
    }

    @Override
    public Key key() {
        return key;
    }

    public String namespace() {
        return key.namespace();
    }

    public String value() {
        return key.value();
    }

    public String asString() {
        return key.asString();
    }

    @Override
    public boolean equals(Object obj) {
        return this == obj || (obj instanceof AttachmentType other && key.equals(other.key));
    }

    @Override
    public int hashCode() {
        return key.hashCode();
    }

    @Override
    public String toString() {
        return key.asString();
    }
}
