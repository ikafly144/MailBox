package net.sabafly.mailBox.mail;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.key.KeyPattern;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PluginUser;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

@NullMarked
public final class PluginMailUser implements PluginUser {

    @SuppressWarnings("PatternValidation")
    @ApiStatus.Internal
    public static PluginMailUser createPlugin(
            UUID uuid,
            String name,
            @KeyPattern.Namespace String namespace,
            @Nullable Plugin plugin,
            @Nullable String skinId) {
        return new PluginMailUser(uuid, name, namespace.toLowerCase(Locale.ROOT), plugin, MailUser.sanitizeName(name),
                skinId);
    }

    @SuppressWarnings("PatternValidation")
    public static PluginMailUser createPlugin(
            String name,
            Plugin plugin,
            @Nullable String skinId) {
        return createPlugin(UUID.randomUUID(), name, plugin.namespace(), plugin, skinId);
    }

    @SuppressWarnings("PatternValidation")
    public static PluginMailUser createPlugin(
            String name,
            String pluginId,
            @Nullable String skinId) {
        Objects.requireNonNull(pluginId, "pluginId");
        String normalized = pluginId.toLowerCase(Locale.ROOT);
        Plugin plugin = Bukkit.getServer() != null ? Bukkit.getPluginManager().getPlugin(pluginId) : null;
        return createPlugin(UUID.randomUUID(), name, normalized, plugin, skinId);
    }

    private final UUID uuid;
    private final String name;
    @KeyPattern.Namespace
    private final String namespace;
    private final @Nullable Plugin plugin;
    private final Key key;
    private final @Nullable String skinId;

    @SuppressWarnings("PatternValidation")
    private PluginMailUser(
            UUID uuid,
            String name,
            @KeyPattern.Namespace String namespace,
            @Nullable Plugin plugin,
            @KeyPattern.Value String keyValue,
            @Nullable String skinId) {
        this.uuid = Objects.requireNonNull(uuid, "uuid");
        this.name = Objects.requireNonNull(name, "name");
        this.namespace = Objects.requireNonNull(namespace, "namespace");
        this.plugin = plugin;
        this.key = Key.key(namespace, keyValue);
        this.skinId = skinId;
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
    public String pluginId() {
        return namespace;
    }

    public @Nullable Plugin plugin() {
        return plugin;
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
        return "PluginMailUser{id=" + uuid + ", key=" + key.asMinimalString() + '}';
    }
}
