package net.sabafly.mailbox.api.attachment;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

/**
 * Represents a persisted attachment bound to a delivered
 * {@link net.sabafly.mailbox.api.model.Mail}.
 *
 * @param <C> content payload type
 */
public interface MailAttachment<C extends AttachmentContent<?>> extends Attachment<C> {

    UUID id();

    boolean claimed();

    boolean expired();

    boolean canClaim();

    @Nullable
    Instant receivedAt();

    @Nullable
    Instant expiresAt();
}
