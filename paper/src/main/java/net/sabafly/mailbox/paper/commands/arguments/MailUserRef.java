package net.sabafly.mailbox.paper.commands.arguments;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.storage.DataStore;
import org.jspecify.annotations.NullMarked;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Deferred reference to a {@link MailUser} parsed synchronously by
 * {@link MailUserArgumentType} without blocking the command thread.
 */
@NullMarked
public record MailUserRef(Key address) {

    public MailUserRef {
        Objects.requireNonNull(address, "address");
    }

    /**
     * Resolves this address asynchronously against the active {@link DataStore},
     * filtering out inactive users.
     */
    public CompletableFuture<Optional<MailUser>> resolve() {
        return resolve(MailBoxPaper.dataStore());
    }

    /**
     * Resolves this address asynchronously against the given {@link DataStore},
     * filtering out inactive users.
     */
    public CompletableFuture<Optional<MailUser>> resolve(DataStore store) {
        Objects.requireNonNull(store, "store");
        return store.users().getUserByAddress(address)
                .thenApply(opt -> opt.filter(MailUser::isActive));
    }

    /**
     * Resolves this address asynchronously against the active {@link DataStore},
     * failing with {@link MailException.ErrorCode#USER_NOT_FOUND} when missing or inactive.
     */
    public CompletableFuture<MailUser> resolveRequired() {
        return resolveRequired(MailBoxPaper.dataStore());
    }

    /**
     * Resolves this address asynchronously against the given {@link DataStore},
     * failing with {@link MailException.ErrorCode#USER_NOT_FOUND} when missing or inactive.
     */
    public CompletableFuture<MailUser> resolveRequired(DataStore store) {
        return resolve(store).thenApply(opt -> opt.orElseThrow(
                () -> MailException.userNotFound(address.asMinimalString())));
    }
}
