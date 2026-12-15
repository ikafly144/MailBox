package net.sabafly.mailbox.api.attachment;

import java.util.Objects;

/**
 * Immutable platform-independent item payload backed by {@link MailItem}.
 */
public record ItemContent(MailItem value) implements AttachmentContent<MailItem> {

    public ItemContent {
        Objects.requireNonNull(value, "value");
    }
}
