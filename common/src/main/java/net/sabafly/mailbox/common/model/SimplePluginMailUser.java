package net.sabafly.mailbox.common.model;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.key.KeyPattern;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.model.UserStatus;
import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Platform-independent {@link PluginUser} implementation without any server-platform
 * plugin reference.
 */
@NullMarked
public final class SimplePluginMailUser implements PluginUser {

    @SuppressWarnings("PatternValidation")
    @ApiStatus.Internal
    public static SimplePluginMailUser create(
            UUID uuid,
            String name,
            @KeyPattern.Namespace String namespace,
            @Nullable String skinId,
            UserStatus status) {
        String normalizedNamespace = Objects.requireNonNull(namespace, "namespace").toLowerCase(Locale.ROOT);
        return new SimplePluginMailUser(
                uuid,
                name,
                normalizedNamespace,
                MailUser.sanitizeName(name),
                skinId,
                status);
    }

    @SuppressWarnings("PatternValidation")
    public static SimplePluginMailUser create(
            String name,
            @KeyPattern.Namespace String namespace,
            @Nullable String skinId) {
        return create(UUID.randomUUID(), name, namespace, skinId, UserStatus.ACTIVE);
    }

    private final UUID uuid;
    private final String name;
    @KeyPattern.Namespace
    private final String namespace;
    private final Key key;
    private final @Nullable String skinId;
    private final UserStatus status;

    @SuppressWarnings("PatternValidation")
    private SimplePluginMailUser(
            UUID uuid,
            String name,
            @KeyPattern.Namespace String namespace,
            @KeyPattern.Value String keyValue,
            @Nullable String skinId,
            UserStatus status) {
        this.uuid = Objects.requireNonNull(uuid, "uuid");
        this.name = Objects.requireNonNull(name, "name");
        this.namespace = Objects.requireNonNull(namespace, "namespace");
        this.key = Key.key(namespace, keyValue);
        this.skinId = skinId;
        this.status = Objects.requireNonNull(status, "status");
    }

    public SimplePluginMailUser withStatus(UserStatus newStatus) {
        return new SimplePluginMailUser(uuid, name, namespace, key.value(), skinId, newStatus);
    }

    @Override
    public UUID id() {
        return uuid;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Key key() {
        return key;
    }

    @Override
    public UserStatus status() {
        return status;
    }

    @Override
    public String pluginId() {
        return namespace;
    }

    @KeyPattern.Namespace
    @Override
    public String namespace() {
        return namespace;
    }

    public @Nullable String skinId() {
        return skinId;
    }

    @Override
    public @Nullable URI skinUrl() {
        if (skinId == null || skinId.isBlank()) {
            return null;
        }
        try {
            return URI.create("https://textures.minecraft.net/texture/" + skinId);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Override
    public boolean equals(@Nullable Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof MailUser other)) {
            return false;
        }
        return uuid.equals(other.id());
    }

    @Override
    public int hashCode() {
        return uuid.hashCode();
    }

    @Override
    public String toString() {
        return "SimplePluginMailUser{id=" + uuid + ", key=" + key.asMinimalString() + ", status=" + status + '}';
    }
}
