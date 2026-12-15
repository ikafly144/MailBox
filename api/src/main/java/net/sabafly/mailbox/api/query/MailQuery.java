package net.sabafly.mailbox.api.query;

import net.kyori.adventure.key.Key;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * Query specification for searching, filtering, sorting, and paginating inbox
 * mails.
 */
public record MailQuery(
        @Nullable String searchText,
        ReadFilter readFilter,
        AttachmentFilter attachmentFilter,
        MailSort sort,
        int page,
        int pageSize,
        CodFilter codFilter,
        List<MetadataFilter> metadataFilters) {

    public static final int DEFAULT_PAGE_SIZE = 10;

    public MailQuery(
            @Nullable String searchText,
            ReadFilter readFilter,
            AttachmentFilter attachmentFilter,
            MailSort sort,
            int page,
            int pageSize) {
        this(searchText, readFilter, attachmentFilter, sort, page, pageSize, CodFilter.ALL, List.of());
    }

    public MailQuery(
            @Nullable String searchText,
            ReadFilter readFilter,
            AttachmentFilter attachmentFilter,
            MailSort sort,
            int page,
            int pageSize,
            CodFilter codFilter) {
        this(searchText, readFilter, attachmentFilter, sort, page, pageSize, codFilter, List.of());
    }

    public MailQuery {
        Objects.requireNonNull(readFilter, "readFilter");
        Objects.requireNonNull(attachmentFilter, "attachmentFilter");
        Objects.requireNonNull(sort, "sort");
        Objects.requireNonNull(codFilter, "codFilter");
        metadataFilters = List.copyOf(Objects.requireNonNull(metadataFilters, "metadataFilters"));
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
        private CodFilter codFilter = CodFilter.ALL;
        private final List<MetadataFilter> metadataFilters = new ArrayList<>();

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

        public Builder codFilter(CodFilter codFilter) {
            this.codFilter = Objects.requireNonNull(codFilter, "codFilter");
            return this;
        }

        public Builder hasMetadata(Key key) {
            return addMetadataFilter(MetadataFilter.hasKey(key));
        }

        public Builder metadataEquals(Key key, String value) {
            return addMetadataFilter(MetadataFilter.equalsValue(key, value));
        }

        public Builder addMetadataFilter(MetadataFilter filter) {
            this.metadataFilters.add(Objects.requireNonNull(filter, "filter"));
            return this;
        }

        public Builder metadataFilters(Collection<MetadataFilter> filters) {
            Objects.requireNonNull(filters, "filters");
            List<MetadataFilter> copy = List.copyOf(filters);
            this.metadataFilters.clear();
            this.metadataFilters.addAll(copy);
            return this;
        }

        public MailQuery build() {
            return new MailQuery(searchText, readFilter, attachmentFilter, sort, page, pageSize, codFilter,
                    metadataFilters);
        }
    }
}
