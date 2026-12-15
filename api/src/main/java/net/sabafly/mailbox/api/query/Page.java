package net.sabafly.mailbox.api.query;


import java.util.List;
import java.util.Objects;

/**
 * Paginated result container.
 *
 * @param <T> element type
 */
public record Page<T>(
        List<T> items,
        int page,
        int pageSize,
        long totalItems) {

    public Page {
        items = List.copyOf(Objects.requireNonNull(items, "items"));
        if (page < 1) {
            throw new IllegalArgumentException("page must be >= 1: " + page);
        }
        if (pageSize < 1) {
            throw new IllegalArgumentException("pageSize must be >= 1: " + pageSize);
        }
        if (totalItems < 0) {
            throw new IllegalArgumentException("totalItems must be >= 0: " + totalItems);
        }
    }

    public int totalPages() {
        if (totalItems == 0) {
            return 1;
        }
        return (int) Math.max(1, (totalItems + pageSize - 1) / pageSize);
    }

    public boolean hasNext() {
        return page < totalPages();
    }

    public boolean hasPrevious() {
        return page > 1;
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }
}
