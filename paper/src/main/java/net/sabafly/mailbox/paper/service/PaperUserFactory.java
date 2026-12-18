package net.sabafly.mailbox.paper.service;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.model.UserStatus;
import net.sabafly.mailbox.common.service.UserServiceImpl;
import net.sabafly.mailbox.paper.mail.PlayerMailUser;
import net.sabafly.mailbox.paper.mail.PluginMailUser;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;

/**
 * Paper-backed {@link UserServiceImpl.UserFactory} producing {@link PlayerMailUser}
 * and {@link PluginMailUser} instances backed by Bukkit's {@link OfflinePlayer}.
 */
@NullMarked
public final class PaperUserFactory implements UserServiceImpl.UserFactory {

    private final BiFunction<UUID, String, OfflinePlayer> offlinePlayerResolver;

    public PaperUserFactory() {
        this((id, _) -> Bukkit.getOfflinePlayer(id));
    }

    public PaperUserFactory(BiFunction<UUID, String, OfflinePlayer> offlinePlayerResolver) {
        this.offlinePlayerResolver = Objects.requireNonNull(offlinePlayerResolver, "offlinePlayerResolver");
    }

    @Override
    public PlayerUser createPlayer(UUID playerId, Key address, UserStatus status, String name) {
        OfflinePlayer offlinePlayer = offlinePlayerResolver.apply(playerId, name);
        return new PlayerMailUser(offlinePlayer, address, status, name);
    }

    @Override
    public PluginUser createPlugin(String name, String pluginId, @Nullable String skinId) {
        return PluginMailUser.createPlugin(name, pluginId, skinId);
    }

    @Override
    public MailUser withStatus(MailUser user, UserStatus status) {
        if (user instanceof PlayerMailUser playerMailUser) {
            return playerMailUser.withStatus(status);
        }
        if (user instanceof PluginMailUser pluginMailUser) {
            return pluginMailUser.withStatus(status);
        }
        return UserServiceImpl.UserFactory.super.withStatus(user, status);
    }
}
