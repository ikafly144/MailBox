package net.sabafly.mailBox.service;

import net.kyori.adventure.key.Key;
import net.sabafly.mailBox.mail.PlayerMailUser;
import net.sabafly.mailBox.mail.PluginMailUser;
import net.sabafly.mailBox.mail.SystemMailUser;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.api.service.UserService;
import net.sabafly.mailbox.api.storage.DataStore;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

@NullMarked
public class UserServiceImpl implements UserService {

    private final DataStore dataStore;
    private final AsyncExecutor executor;

    public UserServiceImpl(DataStore dataStore, AsyncExecutor executor) {
        this.dataStore = Objects.requireNonNull(dataStore, "dataStore");
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    @Override
    public SystemUser systemUser() {
        return SystemMailUser.SYSTEM_USER;
    }

    @Override
    public CompletableFuture<Optional<MailUser>> findById(UUID id) {
        Objects.requireNonNull(id, "id");
        return dataStore.users().getUser(id);
    }

    @Override
    public CompletableFuture<Optional<MailUser>> findByAddress(Key address) {
        Objects.requireNonNull(address, "address");
        return dataStore.users().getUserByAddress(address);
    }

    @SuppressWarnings("PatternValidation")
    @Override
    public CompletableFuture<PlayerUser> getOrCreatePlayer(UUID playerId, String playerName) {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(playerName, "playerName");
        if (playerName.isBlank()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("playerName must not be blank"));
        }
        return executor.supplyAsync(() -> {
            OfflinePlayer offlinePlayer = Bukkit.getOfflinePlayer(playerId);
            if (!offlinePlayer.hasPlayedBefore() && !offlinePlayer.isOnline()) {
                throw MailException.userNotFound("Player has never joined this server: " + playerId);
            }
            Key key = Key.key("minecraft", MailUser.sanitizeName(playerName));
            return new PlayerMailUser(offlinePlayer, key);
        }).thenCompose(mailUser -> dataStore.users().getOrCreateUser(mailUser)
                .thenApply(user -> (PlayerUser) user));
    }

    public CompletableFuture<PlayerUser> getOrCreatePlayer(OfflinePlayer player) {
        Objects.requireNonNull(player, "player");
        PlayerMailUser mailUser = new PlayerMailUser(player, PlayerMailUser.keyOf(player));
        return dataStore.users().getOrCreateUser(mailUser)
                .thenApply(user -> (PlayerUser) user);
    }

    @Override
    public CompletableFuture<PluginUser> registerPluginUser(String pluginId, String name, @Nullable String skinId) {
        Objects.requireNonNull(pluginId, "pluginId");
        Objects.requireNonNull(name, "name");
        if (pluginId.isBlank()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("pluginId must not be blank"));
        }
        PluginMailUser pluginUser = PluginMailUser.createPlugin(name, pluginId, skinId);
        return dataStore.users().createUser(pluginUser).thenApply(created -> {
            if (!created) {
                throw MailException.userAlreadyExists(pluginUser.key().asMinimalString());
            }
            return pluginUser;
        });
    }

    @SuppressWarnings("PatternValidation")
    @Override
    public CompletableFuture<Optional<PluginUser>> findPluginUser(String pluginId, String name) {
        Objects.requireNonNull(pluginId, "pluginId");
        Objects.requireNonNull(name, "name");
        if (pluginId.isBlank()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("pluginId must not be blank"));
        }
        Key key = Key.key(pluginId.toLowerCase(Locale.ROOT), MailUser.sanitizeName(name));
        return dataStore.users().getUserByAddress(key).thenApply(found -> found
                .filter(PluginUser.class::isInstance)
                .map(PluginUser.class::cast));
    }

    @Override
    public CompletableFuture<List<MailUser>> listAll() {
        return dataStore.users().getAllUsers();
    }
}
