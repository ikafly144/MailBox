package net.sabafly.mailbox.api.storage;

import java.util.Objects;

/**
 * Associates a {@link StoredMailTemplate} with a specific delivery interval index.
 */
public record UserTemplateEntry(StoredMailTemplate template, int interval) {

    public UserTemplateEntry {
        Objects.requireNonNull(template, "template");
    }
}
