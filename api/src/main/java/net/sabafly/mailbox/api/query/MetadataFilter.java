package net.sabafly.mailbox.api.query;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.model.MailMetadata;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * Filter criterion matching mails by metadata key presence or exact value.
 *
 * @param key   canonical metadata key (may belong to the {@code mailbox}
 *              namespace for read queries)
 * @param value exact expected string value, or {@code null} to match any mail
 *              that contains {@code key}
 */
public record MetadataFilter(Key key, @Nullable String value) {

    public MetadataFilter {
        key = MailMetadata.normalizeKey(key);
    }

    /**
     * Creates a filter matching mails that have the specified key regardless of
     * its value.
     *
     * @param key metadata key
     * @return presence filter
     */
    public static MetadataFilter hasKey(Key key) {
        return new MetadataFilter(key, null);
    }

    /**
     * Creates a filter matching mails where {@code key} equals {@code value}.
     *
     * @param key   metadata key
     * @param value exact expected value
     * @return equality filter
     */
    public static MetadataFilter equalsValue(Key key, String value) {
        return new MetadataFilter(key, Objects.requireNonNull(value, "value"));
    }

    /**
     * @return {@code true} if this filter checks only for key presence without a
     *         value constraint
     */
    public boolean isKeyPresenceOnly() {
        return value == null;
    }
}
