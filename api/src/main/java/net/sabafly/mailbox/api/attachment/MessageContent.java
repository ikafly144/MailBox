package net.sabafly.mailbox.api.attachment;

import net.kyori.adventure.text.Component;

import java.util.Objects;

/**
 * Adventure component message payload shown when opened.
 */
public record MessageContent(Component value) implements AttachmentContent<Component> {

    public MessageContent {
        Objects.requireNonNull(value, "value");
    }
}
