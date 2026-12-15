package net.sabafly.mailBox.service;

import net.kyori.adventure.key.Key;
import net.sabafly.mailBox.database.Database;
import net.sabafly.mailBox.mail.PlayerMailUser;
import net.sabafly.mailBox.mail.PluginMailUser;
import net.sabafly.mailBox.mail.SystemMailUser;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.model.SystemUser;
import net.sabafly.mailbox.api.service.UserService;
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

    private final Database database;
    private final AsyncExecutor executor;

    public UserServiceImpl(Database database, AsyncExecutor executor) {
        this.database = Objects.requireNonNull(database, "database");
        this.executor = Objects.requireNonNull(executor, "executor");
    }

    @Override
    public SystemUser systemUser() {
        return SystemMailUser.SYSTEM_USER;
    }

    @Override
    public CompletableFuture<Optional<MailUser>> findById(UUID id) {
        Objects.requireNonNull(id, "id");
        return executor.supplyAsync(() -> Optional.ofNullable(database.getUser(id)));
    }

    @Override
    public CompletableFuture<Optional<MailUser>> findByAddress(Key address) {
        Objects.requireNonNull(address, "address");
        return executor.supplyAsync(() -> Optional.ofNullable(database.getUserByAddress(address)));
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
            PlayerMailUser mailUser = new PlayerMailUser(offlinePlayer, key);
            return database.getOrCreateUser(mailUser);
        });
    }

    public CompletableFuture<PlayerUser> getOrCreatePlayer(OfflinePlayer player) {
        Objects.requireNonNull(player, "player");
        return executor.supplyAsync(() -> {
            PlayerMailUser mailUser = new PlayerMailUser(player, PlayerMailUser.keyOf(player));
            return database.getOrCreateUser(mailUser);
        });
    }

    @Override
    public CompletableFuture<PluginUser> registerPluginUser(String pluginId, String name, @Nullable String skinId) {
        Objects.requireNonNull(pluginId, "pluginId");
        Objects.requireNonNull(name, "name");
        if (pluginId.isBlank()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("pluginId must not be blank"));
        }
        return executor.supplyAsync(() -> {
            PluginMailUser pluginUser = PluginMailUser.createPlugin(name, pluginId, skinId);
            if (!database.createUser(pluginUser)) {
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
        return executor.supplyAsync(() -> {
            MailUser found = database.getUserByAddress(key);
            if (found instanceof PluginUser pluginUser) {
                return Optional.of(pluginUser);
            }
            return Optional.empty();
        });
    }

    @Override
    public CompletableFuture<List<MailUser>> listAll() {
        return executor.supplyAsync(database::getAllUsers);
    }
}
