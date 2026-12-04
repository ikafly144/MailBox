package net.sabafly.mailbox.api.query;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Summary of a bulk mail operation (such as bulk mark-read or bulk delete).
 */
public record BulkOperationResult(
        int succeeded,
        int skipped,
        List<UUID> affectedIds,
        List<UUID> skippedIds
) {

    public BulkOperationResult {
        affectedIds = List.copyOf(Objects.requireNonNull(affectedIds, "affectedIds"));
        skippedIds = List.copyOf(Objects.requireNonNull(skippedIds, "skippedIds"));
    }

    public static BulkOperationResult empty() {
        return new BulkOperationResult(0, 0, List.of(), List.of());
    }
}
