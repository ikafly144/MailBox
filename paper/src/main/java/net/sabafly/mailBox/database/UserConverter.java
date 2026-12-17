package net.sabafly.mailBox.database;

import com.google.common.base.Preconditions;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonSerializationContext;
import com.google.gson.JsonSerializer;
import net.kyori.adventure.key.Key;
import net.sabafly.mailBox.gson.deserializer.OfflinePlayerDeserializer;
import net.sabafly.mailBox.mail.PlayerMailUser;
import net.sabafly.mailBox.mail.PluginMailUser;
import net.sabafly.mailBox.mail.SystemMailUser;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.UserStatus;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.io.Reader;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

@NullMarked
public class UserConverter {

    private static final Gson USER_GSON = new GsonBuilder()
            .registerTypeHierarchyAdapter(BaseUser.class, new BaseUser.UserDeserializer())
            .create();

    public static @Nullable <U extends MailUser> U readUser(UUID uuid, Reader reader, @Nullable Key key) {
        return readUser(uuid, reader, key, UserStatus.ACTIVE);
    }

    @SuppressWarnings("unchecked")
    public static @Nullable <U extends MailUser> U readUser(UUID uuid, Reader reader, @Nullable Key key, UserStatus status) {
        BaseUser<?> baseUser = USER_GSON.fromJson(reader, BaseUser.class);
        if (baseUser == null) {
            return null;
        }
        return (U) baseUser.toUser(uuid, key, Objects.requireNonNull(status, "status"));
    }

    public static byte[] toJson(MailUser user) {
        BaseUser<?> baseUser = switch (user) {
            case PlayerMailUser playerMailUser -> new PlayerUser(playerMailUser.player(), playerMailUser.persistedName());
            case PluginMailUser pluginMailUser ->
                new PluginUser(pluginMailUser.namespace(), pluginMailUser.name(), pluginMailUser.skinId());
            case SystemMailUser systemMailUser -> new DummyUser(systemMailUser.name(), systemMailUser.skinId());
            default -> throw new IllegalArgumentException("Unknown user type: " + user.getClass().getSimpleName());
        };
        return USER_GSON.toJson(baseUser).getBytes(StandardCharsets.UTF_8);
    }

    abstract static class BaseUser<U extends MailUser> {

        enum UserType {
            dummy(DummyUser.class),
            player(PlayerUser.class),
            plugin(PluginUser.class);

            private final Class<? extends BaseUser<?>> clazz;

            UserType(Class<? extends BaseUser<?>> clazz) {
                this.clazz = clazz;
            }
        }

        BaseUser() {
        }

        public abstract UserType type();

        public abstract U toUser(UUID uuid, @Nullable Key key, UserStatus status);

        protected abstract @Nullable Key defaultKey();

        static class UserDeserializer implements JsonDeserializer<BaseUser<?>>, JsonSerializer<BaseUser<?>> {

            private static final Gson CHILD_GSON = new GsonBuilder()
                    .registerTypeHierarchyAdapter(OfflinePlayer.class, new OfflinePlayerDeserializer())
                    .registerTypeAdapter(PlayerUser.class, new PlayerUser.PlayerUserDeserializer())
                    .registerTypeAdapter(DummyUser.class, new DummyUser.DummyUserDeserializer())
                    .registerTypeAdapter(PluginUser.class, new PluginUser.PluginUserDeserializer())
                    .create();

            @Override
            public BaseUser<?> deserialize(JsonElement json, Type typeOfT, JsonDeserializationContext context)
                    throws JsonParseException {
                var obj = json.getAsJsonObject();
                var type = CHILD_GSON.fromJson(obj.get("type"), UserType.class);
                return CHILD_GSON.fromJson(obj.get("data"), type.clazz);
            }

            @Override
            public JsonElement serialize(BaseUser<?> src, Type typeOfSrc, JsonSerializationContext context) {
                var element = CHILD_GSON.toJsonTree(src);
                if (!element.isJsonObject()) {
                    throw new IllegalArgumentException("Unexpected element type");
                }
                JsonObject wrapper = new JsonObject();
                wrapper.addProperty("type", src.type().name());
                wrapper.add("data", element);
                return wrapper;
            }
        }
    }

    static class PlayerUser extends BaseUser<PlayerMailUser> {
        public final OfflinePlayer player;
        public final @Nullable String name;

        PlayerUser(OfflinePlayer player) {
            this(player, null);
        }

        PlayerUser(OfflinePlayer player, @Nullable String name) {
            this.player = Objects.requireNonNull(player, "player");
            this.name = (name != null && !name.isBlank()) ? name : null;
        }

        @Override
        public UserType type() {
            return UserType.player;
        }

        @Override
        public PlayerMailUser toUser(UUID uuid, @Nullable Key key, UserStatus status) {
            var resolvedKey = key != null ? key : defaultKey();
            if (resolvedKey == null) {
                throw new IllegalStateException("Cannot determine key for player user: " + uuid);
            }
            return new PlayerMailUser(this.player, resolvedKey, status, this.name);
        }

        @SuppressWarnings("PatternValidation")
        @Override
        protected @Nullable Key defaultKey() {
            var resolvedName = (this.name != null && !this.name.isBlank()) ? this.name : this.player.getName();
            if (resolvedName == null || resolvedName.isBlank()) {
                return null;
            }
            return Key.key("minecraft", MailUser.sanitizeName(resolvedName));
        }

        static class PlayerUserDeserializer implements JsonDeserializer<PlayerUser> {
            private static final Gson OFFLINE_PLAYER_GSON = new GsonBuilder()
                    .registerTypeHierarchyAdapter(OfflinePlayer.class, new OfflinePlayerDeserializer())
                    .create();

            @Override
            public PlayerUser deserialize(JsonElement json, Type typeOfT, JsonDeserializationContext context)
                    throws JsonParseException {
                var jsonObj = json.getAsJsonObject();
                if (jsonObj == null)
                    throw new JsonParseException("Expected JsonObject");
                var player = OFFLINE_PLAYER_GSON.fromJson(jsonObj.get("player"), OfflinePlayer.class);
                if (player == null)
                    throw new JsonParseException("Player cannot be null");
                String persistedName = readOptionalString(jsonObj, "name");
                return new PlayerUser(player, persistedName);
            }
        }
    }

    static class DummyUser extends BaseUser<SystemMailUser> {
        public final String name;
        public final @Nullable String skinId;

        DummyUser(String name, @Nullable String skinId) {
            Preconditions.checkArgument(!name.isBlank(), "Name cannot be blank");
            this.name = name;
            this.skinId = skinId;
        }

        @Override
        public UserType type() {
            return UserType.dummy;
        }

        @SuppressWarnings("PatternValidation")
        @Override
        public SystemMailUser toUser(UUID uuid, @Nullable Key key, UserStatus status) {
            if (uuid.equals(SystemMailUser.SYSTEM_UUID)) {
                return SystemMailUser.SYSTEM_USER;
            }
            Key resolved = key != null ? key : defaultKey();
            return SystemMailUser.createUser(uuid, this.name, resolved.value(), this.skinId);
        }

        @Override
        protected Key defaultKey() {
            return Key.key("mailbox", MailUser.sanitizeName(this.name));
        }

        static class DummyUserDeserializer implements JsonDeserializer<DummyUser> {
            @Override
            public DummyUser deserialize(JsonElement json, Type typeOfT, JsonDeserializationContext context)
                    throws JsonParseException {
                var jsonObj = json.getAsJsonObject();
                if (jsonObj == null)
                    throw new JsonParseException("Expected JsonObject");
                var nameElem = jsonObj.get("name");
                if (nameElem == null || nameElem.isJsonNull()) {
                    throw new JsonParseException("Name cannot be null for dummy user");
                }
                String name = nameElem.getAsString();
                String skinId = readOptionalString(jsonObj, "skin_id", "skinId");
                return new DummyUser(name, skinId);
            }
        }
    }

    static class PluginUser extends BaseUser<PluginMailUser> {
        public final String namespace;
        public final String name;
        public final @Nullable String skinId;

        PluginUser(String namespace, String name, @Nullable String skinId) {
            Preconditions.checkArgument(!namespace.isBlank(), "Namespace cannot be blank");
            Preconditions.checkArgument(!name.isBlank(), "Name cannot be blank");
            this.namespace = namespace;
            this.name = name;
            this.skinId = skinId;
        }

        @Override
        public UserType type() {
            return UserType.plugin;
        }

        @SuppressWarnings("PatternValidation")
        @Override
        public PluginMailUser toUser(UUID uuid, @Nullable Key key, UserStatus status) {
            if (key != null && !key.namespace().equalsIgnoreCase(namespace)) {
                throw new IllegalStateException("Key namespace does not match plugin user namespace");
            }
            @Nullable
            Plugin plugin = Bukkit.getServer() != null
                    ? Bukkit.getPluginManager().getPlugin(namespace)
                    : null;
            return PluginMailUser.createPlugin(uuid, name, namespace, plugin, skinId, status);
        }

        @Override
        protected @Nullable Key defaultKey() {
            return null;
        }

        static class PluginUserDeserializer implements JsonDeserializer<PluginUser> {
            @Override
            public PluginUser deserialize(JsonElement json, Type typeOfT, JsonDeserializationContext context)
                    throws JsonParseException {
                var jsonObj = json.getAsJsonObject();
                if (jsonObj == null)
                    throw new JsonParseException("Expected JsonObject");
                var nsElem = jsonObj.get("namespace");
                var nameElem = jsonObj.get("name");
                if (nsElem == null || nsElem.isJsonNull()) {
                    throw new JsonParseException("Namespace cannot be null for plugin user");
                }
                if (nameElem == null || nameElem.isJsonNull()) {
                    throw new JsonParseException("Name cannot be null for plugin user");
                }
                String skinId = readOptionalString(jsonObj, "skin_id", "skinId");
                return new PluginUser(nsElem.getAsString(), nameElem.getAsString(), skinId);
            }
        }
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
