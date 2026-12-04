package net.sabafly.mailbox.api.attachment;

/**
 * Typed payload carried by an {@link Attachment}.
 *
 * @param <V> value type held by this content
 */
public sealed interface AttachmentContent<V> permits ItemContent, CommandContent, MessageContent, VaultValueContent {

    V value();
}
