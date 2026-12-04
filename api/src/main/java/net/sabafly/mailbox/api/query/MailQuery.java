package net.sabafly.mailbox.api.query;

import com.google.common.base.Preconditions;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * Query specification for searching, filtering, sorting, and paginating inbox mails.
 */
public record MailQuery(
        @Nullable String searchText,
        ReadFilter readFilter,
        AttachmentFilter attachmentFilter,
        MailSort sort,
        int page,
        int pageSize
) {

    public static final int DEFAULT_PAGE_SIZE = 10;

    public MailQuery {
        Objects.requireNonNull(readFilter, "readFilter");
        Objects.requireNonNull(attachmentFilter, "attachmentFilter");
        Objects.requireNonNull(sort, "sort");
        Preconditions.checkArgument(page >= 1, "page must be >= 1: " + page);
        Preconditions.checkArgument(pageSize >= 1, "pageSize must be >= 1: " + pageSize);
        if (searchText != null) {
            searchText = searchText.trim();
            if (searchText.isEmpty()) {
                searchText = null;
            }
        }
    }

    public static MailQuery defaultQuery() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private @Nullable String searchText;
        private ReadFilter readFilter = ReadFilter.ALL;
        private AttachmentFilter attachmentFilter = AttachmentFilter.ALL;
        private MailSort sort = MailSort.NEWEST_FIRST;
        private int page = 1;
        private int pageSize = DEFAULT_PAGE_SIZE;

        private Builder() {
        }

        public Builder searchText(@Nullable String searchText) {
            this.searchText = searchText;
            return this;
        }

        public Builder readFilter(ReadFilter readFilter) {
            this.readFilter = Objects.requireNonNull(readFilter, "readFilter");
            return this;
        }

        public Builder attachmentFilter(AttachmentFilter attachmentFilter) {
            this.attachmentFilter = Objects.requireNonNull(attachmentFilter, "attachmentFilter");
            return this;
        }

        public Builder sort(MailSort sort) {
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

        public MailQuery build() {
            return new MailQuery(searchText, readFilter, attachmentFilter, sort, page, pageSize);
        }
    }
}
