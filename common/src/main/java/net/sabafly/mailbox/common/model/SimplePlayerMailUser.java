package net.sabafly.mailbox.common.model;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.UserStatus;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.Objects;
import java.util.UUID;

/**
 * Platform-independent {@link PlayerUser} implementation backed purely by UUID,
 * key, status, and optional persisted display name.
 */
@NullMarked
public record SimplePlayerMailUser(
        UUID id,
        Key key,
        UserStatus status,
        @Nullable String persistedName) implements PlayerUser {

    public SimplePlayerMailUser(UUID id, Key key) {
        this(id, key, UserStatus.ACTIVE, null);
    }

    public SimplePlayerMailUser(UUID id, Key key, UserStatus status) {
        this(id, key, status, null);
    }

    public SimplePlayerMailUser {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(status, "status");
        if (!key.namespace().equals("minecraft")) {
            throw new IllegalArgumentException("Key namespace must be 'minecraft' for SimplePlayerMailUser");
        }
        persistedName = (persistedName != null && !persistedName.isBlank()) ? persistedName : null;
    }

    public SimplePlayerMailUser withStatus(UserStatus newStatus) {
        return new SimplePlayerMailUser(id, key, newStatus, persistedName);
    }

    @Override
    public String name() {
        if (persistedName != null && !persistedName.isBlank()) {
            return persistedName;
        }
        return id.toString();
    }

    @Override
    public @Nullable URI skinUrl() {
        return null;
    }

    @Override
    public boolean equals(@Nullable Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof MailUser other)) {
            return false;
        }
        return id.equals(other.id());
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }
}
