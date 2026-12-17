package net.sabafly.mailbox.api.query;

import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.Objects;

/**
 * Query specification for searching, filtering, sorting, and paginating registered mail users.
 */
public record UserQuery(
        @Nullable String searchText,
        StatusFilter statusFilter,
        UserTypeFilter userTypeFilter,
        @Nullable String namespace,
        UserSort sort,
        int page,
        int pageSize) {

    public static final int DEFAULT_PAGE_SIZE = 20;

    public enum StatusFilter {
        ALL,
        ACTIVE,
        DISABLED
    }

    public enum UserTypeFilter {
        ALL,
        PLAYER,
        PLUGIN,
        SYSTEM
    }

    public enum UserSort {
        NAME_ASC,
        NAME_DESC,
        ADDRESS_ASC,
        ADDRESS_DESC
    }

    public UserQuery {
        Objects.requireNonNull(statusFilter, "statusFilter");
        Objects.requireNonNull(userTypeFilter, "userTypeFilter");
        Objects.requireNonNull(sort, "sort");
        if (page < 1) {
            throw new IllegalArgumentException("page must be >= 1: " + page);
        }
        if (pageSize < 1) {
            throw new IllegalArgumentException("pageSize must be >= 1: " + pageSize);
        }
        if (searchText != null) {
            searchText = searchText.trim();
            if (searchText.isEmpty()) {
                searchText = null;
            }
        }
        if (namespace != null) {
            namespace = namespace.trim().toLowerCase(Locale.ROOT);
            if (namespace.isEmpty()) {
                namespace = null;
            }
        }
    }

    public long offset() {
        return (long) (page - 1) * pageSize;
    }

    public static UserQuery defaultQuery() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private @Nullable String searchText;
        private StatusFilter statusFilter = StatusFilter.ALL;
        private UserTypeFilter userTypeFilter = UserTypeFilter.ALL;
        private @Nullable String namespace;
        private UserSort sort = UserSort.NAME_ASC;
        private int page = 1;
        private int pageSize = DEFAULT_PAGE_SIZE;

        private Builder() {
        }

        public Builder searchText(@Nullable String searchText) {
            this.searchText = searchText;
            return this;
        }

        public Builder statusFilter(StatusFilter statusFilter) {
            this.statusFilter = Objects.requireNonNull(statusFilter, "statusFilter");
            return this;
        }

        public Builder userTypeFilter(UserTypeFilter userTypeFilter) {
            this.userTypeFilter = Objects.requireNonNull(userTypeFilter, "userTypeFilter");
            return this;
        }

        public Builder namespace(@Nullable String namespace) {
            this.namespace = namespace;
            return this;
        }

        public Builder sort(UserSort sort) {
            this.sort = Objects.requireNonNull(sort, "sort");
            return this;
        }

        public Builder page(int page) {
            this.page = page;
            return this;
        }

        public Builder pageSize(int pageSize) {
            this.pageSize = pageSize;
            return this;
        }

        public UserQuery build() {
            return new UserQuery(searchText, statusFilter, userTypeFilter, namespace, sort, page, pageSize);
        }
    }
}
