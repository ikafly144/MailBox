package net.sabafly.mailbox.common.model;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.key.KeyPattern;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.SystemUser;
import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

@NullMarked
public final class SystemMailUser implements SystemUser {

    public static final UUID SYSTEM_UUID = new UUID(0, 0);
    public static final SystemMailUser SYSTEM_USER = new SystemMailUser(
            SYSTEM_UUID,
            "System",
            Key.key("mailbox", "system"),
            "40b05e699d28b3a278a92d169dca9d57c0791d07994d82de3f9ed4a48afe0e1d");

    private static volatile Supplier<@Nullable String> systemNameProvider = () -> null;

    /**
     * Registers a platform-supplied display name resolver for {@link #SYSTEM_USER}.
     * Passing {@code null} resets to the default {@code "System"} name.
     */
    public static void setSystemNameProvider(@Nullable Supplier<@Nullable String> provider) {
        systemNameProvider = provider != null ? provider : () -> null;
    }

    @ApiStatus.Internal
    public static SystemMailUser createUser(
            UUID uuid,
            String name,
            @KeyPattern.Value String keyValue,
            @Nullable String skinId) {
        if (uuid.equals(SYSTEM_UUID)) {
            return SYSTEM_USER;
        }
        return new SystemMailUser(uuid, name, Key.key("mailbox", keyValue), skinId);
    }

    @ApiStatus.Internal
    public static SystemMailUser createUser(
            String name,
            @KeyPattern.Value String keyValue,
            @Nullable String skinId) {
        return createUser(UUID.randomUUID(), name, keyValue, skinId);
    }

    private final UUID uuid;
    private final String name;
    private final Key key;
    private final @Nullable String skinId;

    private SystemMailUser(UUID uuid, String name, Key key, @Nullable String skinId) {
        this.uuid = Objects.requireNonNull(uuid, "uuid");
        this.name = Objects.requireNonNull(name, "name");
        this.key = Objects.requireNonNull(key, "key");
        this.skinId = skinId;
    }

    @Override
    public UUID id() {
        return uuid;
    }

    @Override
    public String name() {
        if (uuid.equals(SYSTEM_UUID)) {
            String customName = systemNameProvider.get();
            if (customName != null && !customName.isBlank()) {
                return customName;
            }
        }
        return name;
    }

    @Override
    public Key key() {
        return key;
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
        if (this == o)
            return true;
        if (!(o instanceof MailUser other))
            return false;
        return uuid.equals(other.id());
    }

    @Override
    public int hashCode() {
        return uuid.hashCode();
    }

    @Override
    public String toString() {
        return "SystemMailUser{id=" + uuid + ", key=" + key.asMinimalString() + '}';
    }
}
