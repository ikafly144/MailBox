package net.sabafly.mailbox.common.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.common.model.SimplePlayerMailUser;
import net.sabafly.mailbox.common.model.SimplePluginMailUser;
import net.sabafly.mailbox.common.model.SystemMailUser;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

/**
 * Platform-independent JSON codec for persisting {@link MailUser} records in
 * {@code mailbox_users.user_data}.
 *
 * <p>Preserves the exact wire format:
 * {@code {"type":"player"|"dummy"|"plugin","data":{...}}} so databases can be
 * shared seamlessly across Paper, Velocity, and standalone tooling.</p>
 */
@NullMarked
public final class UserCodec {

    private static final Gson GSON = new GsonBuilder().create();

    @FunctionalInterface
    public interface PlayerUserFactory {
        PlayerUser create(UUID uuid, @Nullable Key key, UserStatus status, @Nullable String persistedName);
    }

    @FunctionalInterface
    public interface PluginUserFactory {
        PluginUser create(UUID uuid, String name, String namespace, @Nullable String skinId, UserStatus status);
    }

    private static final UserCodec PLATFORM_INDEPENDENT = new UserCodec(
            UserCodec::createSimplePlayerUser,
            (uuid, name, namespace, skinId, status) -> SimplePluginMailUser.create(uuid, name, namespace, skinId, status),
            user -> user instanceof SimplePlayerMailUser simple ? simple.persistedName() : user.name(),
            user -> user instanceof SimplePluginMailUser simple ? simple.skinId() : extractSkinId(user));

    private final PlayerUserFactory playerUserFactory;
    private final PluginUserFactory pluginUserFactory;
    private final Function<PlayerUser, @Nullable String> playerPersistedNameExtractor;
    private final Function<PluginUser, @Nullable String> pluginSkinIdExtractor;

    public UserCodec(
            PlayerUserFactory playerUserFactory,
            PluginUserFactory pluginUserFactory,
            Function<PlayerUser, @Nullable String> playerPersistedNameExtractor,
            Function<PluginUser, @Nullable String> pluginSkinIdExtractor) {
        this.playerUserFactory = Objects.requireNonNull(playerUserFactory, "playerUserFactory");
        this.pluginUserFactory = Objects.requireNonNull(pluginUserFactory, "pluginUserFactory");
        this.playerPersistedNameExtractor = Objects.requireNonNull(
                playerPersistedNameExtractor, "playerPersistedNameExtractor");
        this.pluginSkinIdExtractor = Objects.requireNonNull(pluginSkinIdExtractor, "pluginSkinIdExtractor");
    }

    public static UserCodec platformIndependent() {
        return PLATFORM_INDEPENDENT;
    }

    public @Nullable <U extends MailUser> U readUser(UUID uuid, Reader reader, @Nullable Key key) {
        return readUser(uuid, reader, key, UserStatus.ACTIVE);
    }

    @SuppressWarnings("unchecked")
    public @Nullable <U extends MailUser> U readUser(
            UUID uuid,
            Reader reader,
            @Nullable Key key,
            UserStatus status) {
        Objects.requireNonNull(uuid, "uuid");
        Objects.requireNonNull(reader, "reader");
        Objects.requireNonNull(status, "status");

        JsonElement rootElem = GSON.fromJson(reader, JsonElement.class);
        if (rootElem == null || rootElem.isJsonNull()) {
            return null;
        }
        if (!rootElem.isJsonObject()) {
            throw new JsonParseException("Expected JsonObject");
        }
        JsonObject root = rootElem.getAsJsonObject();
        String type = readOptionalString(root, "type");
        if (type == null) {
            throw new JsonParseException("Missing user type");
        }
        JsonElement dataElem = root.get("data");
        if (dataElem == null || !dataElem.isJsonObject()) {
            throw new JsonParseException("Expected JsonObject for user data");
        }
        JsonObject data = dataElem.getAsJsonObject();

        MailUser user = switch (type) {
            case "player" -> deserializePlayer(uuid, data, key, status);
            case "dummy" -> deserializeDummy(uuid, data, key);
            case "plugin" -> deserializePlugin(uuid, data, key, status);
            default -> throw new JsonParseException("Unknown user type: " + type);
        };
        return (U) user;
    }

    public byte[] toJson(MailUser user) {
        Objects.requireNonNull(user, "user");
        JsonObject wrapper = new JsonObject();
        JsonObject data = new JsonObject();

        switch (user) {
            case PlayerUser playerUser -> {
                wrapper.addProperty("type", "player");
                data.addProperty("player", playerUser.id().toString());
                String persistedName = playerPersistedNameExtractor.apply(playerUser);
                if (persistedName != null && !persistedName.isBlank()) {
                    data.addProperty("name", persistedName);
                }
            }
            case PluginUser pluginUser -> {
                String namespace = pluginUser.namespace();
                String name = pluginUser.name();
                if (namespace.isBlank()) {
                    throw new IllegalArgumentException("Namespace cannot be blank");
                }
                if (name.isBlank()) {
                    throw new IllegalArgumentException("Name cannot be blank");
                }
                wrapper.addProperty("type", "plugin");
                data.addProperty("namespace", namespace);
                data.addProperty("name", name);
                String skinId = pluginSkinIdExtractor.apply(pluginUser);
                if (skinId != null) {
                    data.addProperty("skinId", skinId);
                }
            }
            case SystemMailUser systemMailUser -> {
                String name = systemMailUser.name();
                if (name.isBlank()) {
                    throw new IllegalArgumentException("Name cannot be blank");
                }
                wrapper.addProperty("type", "dummy");
                data.addProperty("name", name);
                if (systemMailUser.skinId() != null) {
                    data.addProperty("skinId", systemMailUser.skinId());
                }
            }
            default -> throw new IllegalArgumentException("Unknown user type: " + user.getClass().getSimpleName());
        }

        wrapper.add("data", data);
        return GSON.toJson(wrapper).getBytes(StandardCharsets.UTF_8);
    }

    private PlayerUser deserializePlayer(UUID rowUuid, JsonObject data, @Nullable Key key, UserStatus status) {
        String playerUuidStr = readOptionalString(data, "player");
        if (playerUuidStr == null || playerUuidStr.isBlank()) {
            throw new JsonParseException("Player cannot be null");
        }
        UUID playerUuid;
        try {
            playerUuid = UUID.fromString(playerUuidStr);
        } catch (IllegalArgumentException e) {
            throw new JsonParseException("Invalid player UUID: " + playerUuidStr, e);
        }
        String persistedName = readOptionalString(data, "name");
        if (persistedName != null && persistedName.isBlank()) {
            persistedName = null;
        }
        return playerUserFactory.create(playerUuid, key, status, persistedName);
    }

    @SuppressWarnings("PatternValidation")
    private SystemMailUser deserializeDummy(UUID uuid, JsonObject data, @Nullable Key key) {
        String name = readOptionalString(data, "name");
        if (name == null) {
            throw new JsonParseException("Name cannot be null for dummy user");
        }
        if (name.isBlank()) {
            throw new IllegalArgumentException("Name cannot be blank");
        }
        String skinId = readOptionalString(data, "skin_id", "skinId");
        if (uuid.equals(SystemMailUser.SYSTEM_UUID)) {
            return SystemMailUser.SYSTEM_USER;
        }
        Key resolved = key != null ? key : Key.key("mailbox", MailUser.sanitizeName(name));
        return SystemMailUser.createUser(uuid, name, resolved.value(), skinId);
    }

    private PluginUser deserializePlugin(UUID uuid, JsonObject data, @Nullable Key key, UserStatus status) {
        String namespace = readOptionalString(data, "namespace");
        String name = readOptionalString(data, "name");
        if (namespace == null) {
            throw new JsonParseException("Namespace cannot be null for plugin user");
        }
        if (name == null) {
            throw new JsonParseException("Name cannot be null for plugin user");
        }
        if (namespace.isBlank()) {
            throw new IllegalArgumentException("Namespace cannot be blank");
        }
        if (name.isBlank()) {
            throw new IllegalArgumentException("Name cannot be blank");
        }
        if (key != null && !key.namespace().equalsIgnoreCase(namespace)) {
            throw new IllegalStateException("Key namespace does not match plugin user namespace");
        }
        String skinId = readOptionalString(data, "skin_id", "skinId");
        return pluginUserFactory.create(uuid, name, namespace, skinId, status);
    }

    @SuppressWarnings("PatternValidation")
    private static PlayerUser createSimplePlayerUser(
            UUID uuid,
            @Nullable Key key,
            UserStatus status,
            @Nullable String persistedName) {
        Key resolvedKey = key;
        if (resolvedKey == null && persistedName != null && !persistedName.isBlank()) {
            resolvedKey = Key.key("minecraft", MailUser.sanitizeName(persistedName));
        }
        if (resolvedKey == null) {
            throw new IllegalStateException("Cannot determine key for player user: " + uuid);
        }
        return new SimplePlayerMailUser(uuid, resolvedKey, status, persistedName);
    }

    private static @Nullable String extractSkinId(PluginUser user) {
        var uri = user.skinUrl();
        if (uri == null) {
            return null;
        }
        String prefix = "https://textures.minecraft.net/texture/";
        String raw = uri.toString();
        return raw.startsWith(prefix) ? raw.substring(prefix.length()) : null;
    }

    private static @Nullable String readOptionalString(JsonObject obj, String... keys) {
        for (String key : keys) {
            JsonElement elem = obj.get(key);
            if (elem != null && !elem.isJsonNull()) {
                return elem.getAsString();
            }
        }
        return null;
    }
}
