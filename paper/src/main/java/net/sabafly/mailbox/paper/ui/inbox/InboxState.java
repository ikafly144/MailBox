package net.sabafly.mailbox.paper.ui.inbox;

import net.kyori.adventure.text.Component;
import net.sabafly.mailbox.api.model.MailUser;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.MailSort;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@NullMarked
public record InboxState(
        MailUser owner,
        String searchText,
        InboxFilter filter,
        MailSort sort,
        int page,
        int pageSize,
        boolean selectionMode,
        Set<UUID> selectedIds,
        @Nullable Component statusMessage) {

    public InboxState {
        Objects.requireNonNull(owner, "owner");
        searchText = searchText == null ? "" : searchText;
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(sort, "sort");
        page = Math.max(1, page);
        pageSize = Math.max(1, pageSize);
        selectedIds = Set.copyOf(Objects.requireNonNull(selectedIds, "selectedIds"));
    }

    public static InboxState initial(MailUser owner, int pageSize) {
        return new InboxState(owner, "", InboxFilter.ALL, MailSort.NEWEST_FIRST, 1, pageSize, false, Set.of(), null);
    }

    public InboxState withSearch(String newSearchText, InboxFilter newFilter) {
        return new InboxState(owner, newSearchText, newFilter, sort, 1, pageSize, selectionMode, selectedIds, null);
    }

    public InboxState withFilter(InboxFilter newFilter) {
        return new InboxState(owner, searchText, newFilter, sort, 1, pageSize, selectionMode, selectedIds, null);
    }

    public InboxState withSort(MailSort newSort) {
        return new InboxState(owner, searchText, filter, newSort, 1, pageSize, selectionMode, selectedIds, null);
    }

    public InboxState nextSort() {
        MailSort next = switch (sort) {
            case NEWEST_FIRST -> MailSort.OLDEST_FIRST;
            case OLDEST_FIRST -> MailSort.UNREAD_FIRST;
            case UNREAD_FIRST -> MailSort.NEWEST_FIRST;
        };
        return withSort(next);
    }

    public InboxState clearSearchAndFilter() {
        return new InboxState(owner, "", InboxFilter.ALL, sort, 1, pageSize, selectionMode, selectedIds, null);
    }

    public boolean hasActiveSearchOrFilter() {
        return !searchText.isBlank() || filter != InboxFilter.ALL;
    }

    public InboxState withPage(int newPage) {
        return new InboxState(owner, searchText, filter, sort, Math.max(1, newPage), pageSize, selectionMode,
                selectedIds, null);
    }

    public InboxState enterSelectionMode() {
        return new InboxState(owner, searchText, filter, sort, page, pageSize, true, selectedIds, null);
    }

    public InboxState exitSelectionMode() {
        return new InboxState(owner, searchText, filter, sort, page, pageSize, false, Set.of(), null);
    }

    public InboxState mergePageSelection(Collection<UUID> pageMailIds, Set<UUID> checkedOnPage) {
        Set<UUID> next = new LinkedHashSet<>(selectedIds);
        pageMailIds.forEach(next::remove);
        next.addAll(checkedOnPage);
        return new InboxState(owner, searchText, filter, sort, page, pageSize, selectionMode, next, statusMessage);
    }

    public InboxState selectAllOnPage(Collection<UUID> pageMailIds) {
        Set<UUID> next = new LinkedHashSet<>(selectedIds);
        next.addAll(pageMailIds);
        return new InboxState(owner, searchText, filter, sort, page, pageSize, selectionMode, next, null);
    }

    public InboxState clearSelection() {
        return new InboxState(owner, searchText, filter, sort, page, pageSize, selectionMode, Set.of(), null);
    }

    public InboxState withStatus(@Nullable Component newStatus) {
        return new InboxState(owner, searchText, filter, sort, page, pageSize, selectionMode, selectedIds, newStatus);
    }

    public MailQuery toQuery() {
        return MailQuery.builder()
                .searchText(searchText)
                .readFilter(filter.readFilter())
                .attachmentFilter(filter.attachmentFilter())
                .codFilter(filter.codFilter())
                .sort(sort)
                .page(page)
                .pageSize(pageSize)
                .build();
    }
}
