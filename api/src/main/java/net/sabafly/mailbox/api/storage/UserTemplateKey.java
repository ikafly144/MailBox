package net.sabafly.mailbox.api.storage;

import java.util.Objects;
import java.util.UUID;

/**
 * Composite key identifying a user's delivery record for a specific template interval.
 */
public record UserTemplateKey(UUID userId, UUID templateId, int interval) {

    public UserTemplateKey {
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(templateId, "templateId");
    }
}
