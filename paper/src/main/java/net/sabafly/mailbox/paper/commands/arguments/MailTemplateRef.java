package net.sabafly.mailbox.paper.commands.arguments;

import net.sabafly.mailbox.paper.storage.PaperAttachmentCodec;
import net.sabafly.mailbox.paper.MailBoxPaper;
import net.sabafly.mailbox.common.mail.MailTemplateImpl;
import net.sabafly.mailbox.common.storage.StorageMapper;
import net.sabafly.mailbox.api.exception.MailException;
import net.sabafly.mailbox.api.storage.DataStore;
import net.sabafly.mailbox.api.storage.StoredMailTemplate;
import net.sabafly.mailbox.api.storage.TemplateStore;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Deferred reference to a {@link MailTemplateImpl} parsed synchronously by
 * {@link MailTemplateArgumentType} without blocking the command thread.
 */
@NullMarked
public record MailTemplateRef(String rawInput, @Nullable UUID parsedId) {

    public MailTemplateRef {
        Objects.requireNonNull(rawInput, "rawInput");
    }

    /**
     * Creates a deferred template reference by capturing the raw input and
     * parsing an optional UUID synchronously.
     */
    public static MailTemplateRef of(String input) {
        Objects.requireNonNull(input, "input");
        UUID id = null;
        try {
            id = UUID.fromString(input);
        } catch (IllegalArgumentException ignored) {
        }
        return new MailTemplateRef(input, id);
    }

    /**
     * Resolves this template asynchronously against the active {@link DataStore}.
     */
    public CompletableFuture<Optional<MailTemplateImpl>> resolve() {
        return resolve(MailBoxPaper.dataStore(), PaperAttachmentCodec.DEFAULT_MAPPER);
    }

    /**
     * Resolves this template asynchronously against the given {@link DataStore}
     * and {@link StorageMapper}, checking by UUID first when present and falling
     * back to case-insensitive subject lookup.
     */
    public CompletableFuture<Optional<MailTemplateImpl>> resolve(DataStore store, StorageMapper mapper) {
        Objects.requireNonNull(store, "store");
        Objects.requireNonNull(mapper, "mapper");
        Optional<TemplateStore> templateStoreOpt = store.templates();
        if (templateStoreOpt.isEmpty()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        TemplateStore ts = templateStoreOpt.get();
        CompletableFuture<Optional<StoredMailTemplate>> lookup = parsedId != null
                ? ts.getTemplate(parsedId).thenCompose(opt -> opt.isPresent()
                        ? CompletableFuture.completedFuture(opt)
                        : ts.getTemplateBySubject(rawInput, true))
                : ts.getTemplateBySubject(rawInput, true);
        return lookup.thenApply(opt -> opt.map(mapper::fromStoredTemplate));
    }

    /**
     * Resolves this template asynchronously against the active {@link DataStore},
     * failing with {@link MailException.ErrorCode#UNSUPPORTED_OPERATION} if templates
     * are unsupported or {@link MailException.ErrorCode#TEMPLATE_NOT_FOUND} when absent.
     */
    public CompletableFuture<MailTemplateImpl> resolveRequired() {
        return resolveRequired(MailBoxPaper.dataStore(), PaperAttachmentCodec.DEFAULT_MAPPER);
    }

    /**
     * Resolves this template asynchronously against the given {@link DataStore}
     * and {@link StorageMapper}, failing if templates are unsupported or not found.
     */
    public CompletableFuture<MailTemplateImpl> resolveRequired(DataStore store, StorageMapper mapper) {
        Objects.requireNonNull(store, "store");
        Objects.requireNonNull(mapper, "mapper");
        if (store.templates().isEmpty()) {
            return CompletableFuture.failedFuture(MailException.unsupportedOperation(
                    "Active DataStore '" + store.id() + "' does not support templates"));
        }
        return resolve(store, mapper).thenApply(opt -> opt.orElseThrow(
                () -> MailException.templateNotFound(rawInput)));
    }
}
