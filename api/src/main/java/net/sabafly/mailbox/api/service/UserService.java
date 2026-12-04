package net.sabafly.mailbox.api.service;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import net.sabafly.mailbox.api.model.PluginUser;
import net.sabafly.mailbox.api.model.SystemUser;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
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

    CompletableFuture<PlayerUser> getOrCreatePlayer(OfflinePlayer player);

    CompletableFuture<PluginUser> registerPluginUser(Plugin plugin, String name, @Nullable String skinId);

    CompletableFuture<Optional<PluginUser>> findPluginUser(Plugin plugin, String name);

    CompletableFuture<List<MailUser>> listAll();
}
