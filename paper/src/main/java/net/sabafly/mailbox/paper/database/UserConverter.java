package net.sabafly.mailbox.paper.database;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.common.storage.UserCodec;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import net.sabafly.mailbox.paper.mail.PluginMailUser;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.io.Reader;
import java.util.UUID;

@NullMarked
public final class UserConverter {

    private static final UserCodec PAPER_CODEC = new UserCodec(
            UserConverter::createPaperPlayerUser,
            UserConverter::createPaperPluginUser,
            user -> user instanceof PlayerMailUser paper ? paper.persistedName() : user.name(),
            user -> user instanceof PluginMailUser paper ? paper.skinId() : null);

    private UserConverter() {
    }

    public static UserCodec codec() {
        return PAPER_CODEC;
    }

    public static @Nullable <U extends MailUser> U readUser(UUID uuid, Reader reader, @Nullable Key key) {
        return PAPER_CODEC.readUser(uuid, reader, key);
    }

    public static @Nullable <U extends MailUser> U readUser(
            UUID uuid,
            Reader reader,
            @Nullable Key key,
            UserStatus status) {
        return PAPER_CODEC.readUser(uuid, reader, key, status);
    }

    public static byte[] toJson(MailUser user) {
        return PAPER_CODEC.toJson(user);
    }

    @SuppressWarnings("PatternValidation")
    private static PlayerUser createPaperPlayerUser(
            UUID uuid,
            @Nullable Key key,
            UserStatus status,
            @Nullable String persistedName) {
        OfflinePlayer player = Bukkit.getOfflinePlayer(uuid);
        Key resolvedKey = key;
        if (resolvedKey == null) {
            String resolvedName = (persistedName != null && !persistedName.isBlank())
                    ? persistedName
                    : player.getName();
            if (resolvedName != null && !resolvedName.isBlank()) {
                resolvedKey = Key.key("minecraft", MailUser.sanitizeName(resolvedName));
            }
        }
        if (resolvedKey == null) {
            throw new IllegalStateException("Cannot determine key for player user: " + uuid);
        }
        return new PlayerMailUser(player, resolvedKey, status, persistedName);
    }

    @SuppressWarnings("PatternValidation")
    private static PluginMailUser createPaperPluginUser(
            UUID uuid,
            String name,
            String namespace,
            @Nullable String skinId,
            UserStatus status) {
        @Nullable Plugin plugin = Bukkit.getServer() != null
                ? Bukkit.getPluginManager().getPlugin(namespace)
                : null;
        return PluginMailUser.createPlugin(uuid, name, namespace, plugin, skinId, status);
    }
}
