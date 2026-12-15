package net.sabafly.mailbox.api.service;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.model.SystemUser;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous service for looking up and registering mail users.
 */
public interface UserService {

    SystemUser systemUser();

    CompletableFuture<Optional<MailUser>> findById(UUID id);

    CompletableFuture<Optional<MailUser>> findByAddress(Key address);

    /**
     * Looks up or registers a player mail user by UUID and username.
     *
     * @param playerId player UUID
     * @param name     player's username
     * @return the existing or newly created {@link PlayerUser}
     */
    CompletableFuture<PlayerUser> getOrCreatePlayer(UUID playerId, String name);

    /**
     * Registers a new virtual mail user owned by an external plugin or mod.
     * <p>
     * Fails exceptionally with {@link MailException}
     * ({@link MailException.ErrorCode#USER_ALREADY_EXISTS}) if a user with the
     * same {@code pluginId} and {@code name} already exists. Use
     * {@link #findPluginUser(String, String)} to look up an existing plugin
     * user.
     *
     * @param pluginId owning plugin/mod identifier (normalized to Adventure
     *                 namespace)
     * @param name     user name within the plugin namespace
     * @param skinId   optional skin identifier / texture reference
     * @return the newly registered {@link PluginUser}
     */
    CompletableFuture<PluginUser> registerPluginUser(String pluginId, String name, @Nullable String skinId);

    CompletableFuture<Optional<PluginUser>> findPluginUser(String pluginId, String name);

    CompletableFuture<List<MailUser>> listAll();
}
