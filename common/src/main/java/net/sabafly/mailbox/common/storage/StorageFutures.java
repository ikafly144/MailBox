package net.sabafly.mailbox.common.storage;

import org.jspecify.annotations.NullMarked;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Utility helpers for unwrapping {@link CompletableFuture} results from
 * {@link net.sabafly.mailbox.api.storage.DataStore} calls without wrapping
 * domain {@link RuntimeException}s (such as {@link net.sabafly.mailbox.api.exception.MailException})
 * in {@link CompletionException}.
 */
@NullMarked
public final class StorageFutures {

    private StorageFutures() {
    }

    public static <T> T await(CompletableFuture<T> future) {
        try {
            return future.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (e.getCause() instanceof Error error) {
                throw error;
            }
            throw e;
        }
    }
}
