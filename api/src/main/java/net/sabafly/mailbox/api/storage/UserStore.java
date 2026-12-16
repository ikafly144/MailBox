package net.sabafly.mailbox.api.storage;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.model.PlayerUser;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous store for {@link MailUser} records and address resolution.
 */
public interface UserStore {

    CompletableFuture<Boolean> createUser(MailUser user);

    <U extends MailUser> CompletableFuture<U> getOrCreateUser(U user);

    CompletableFuture<Optional<MailUser>> getUser(@Nullable UUID uuid);

    CompletableFuture<Optional<MailUser>> getUserByAddress(Key address);

    CompletableFuture<Boolean> isUserExists(UUID uuid);

    CompletableFuture<List<MailUser>> getAllUsers();

    default CompletableFuture<List<PlayerUser>> getAllPlayerUsers() {
        return getAllUsers().thenApply(users -> users.stream()
                .filter(PlayerUser.class::isInstance)
                .map(PlayerUser.class::cast)
                .toList());
    }

    CompletableFuture<Map<UUID, MailUser>> getUsersByIds(Collection<UUID> ids);

    CompletableFuture<List<Key>> getAllUserAddresses();
}
