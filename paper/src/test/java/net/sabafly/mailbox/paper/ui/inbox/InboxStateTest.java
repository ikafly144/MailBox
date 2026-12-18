package net.sabafly.mailbox.paper.ui.inbox;

import net.sabafly.mailbox.common.model.SystemMailUser;
import net.sabafly.mailbox.api.query.AttachmentFilter;
import net.sabafly.mailbox.api.query.CodFilter;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.MailSort;
import net.sabafly.mailbox.api.query.ReadFilter;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class InboxStateTest {

        @Test
        void searchAndFilterResetPageToOne() {
                InboxState state = InboxState.initial(SystemMailUser.SYSTEM_USER, 8)
                                .withPage(3)
                                .withSearch("diamond", InboxFilter.UNCLAIMED_ATTACHMENTS);

                assertEquals(1, state.page());
                assertEquals("diamond", state.searchText());
                assertEquals(InboxFilter.UNCLAIMED_ATTACHMENTS, state.filter());

                MailQuery query = state.toQuery();
                assertEquals("diamond", query.searchText());
                assertEquals(ReadFilter.ALL, query.readFilter());
                assertEquals(AttachmentFilter.HAS_UNCLAIMED, query.attachmentFilter());
                assertEquals(CodFilter.ALL, query.codFilter());

                InboxState codState = InboxState.initial(SystemMailUser.SYSTEM_USER, 8)
                                .withSearch("", InboxFilter.COD_PENDING);
                assertEquals(CodFilter.PENDING, codState.toQuery().codFilter());
        }

        @Test
        void mergePageSelectionPreservesSelectionsOnOtherPages() {
                UUID page1A = UUID.randomUUID();
                UUID page1B = UUID.randomUUID();
                UUID page2A = UUID.randomUUID();
                UUID page2B = UUID.randomUUID();

                InboxState state = InboxState.initial(SystemMailUser.SYSTEM_USER, 8)
                                .enterSelectionMode()
                                .mergePageSelection(List.of(page1A, page1B), Set.of(page1A));

                assertEquals(Set.of(page1A), state.selectedIds());

                // Move to page 2 and check page2B while keeping page1A selected
                InboxState page2State = state.withPage(2)
                                .mergePageSelection(List.of(page2A, page2B), Set.of(page2B));
                assertEquals(Set.of(page1A, page2B), page2State.selectedIds());

                // Uncheck page1A back on page 1
                InboxState backToPage1 = page2State.withPage(1)
                                .mergePageSelection(List.of(page1A, page1B), Set.of(page1B));
                assertEquals(Set.of(page1B, page2B), backToPage1.selectedIds());

                assertTrue(backToPage1.clearSelection().selectedIds().isEmpty());
                assertEquals(Set.of(page1A, page1B),
                                backToPage1.clearSelection().selectAllOnPage(List.of(page1A, page1B)).selectedIds());
        }

        @Test
        void selectionInputKeyContainsOnlyValidDialogIdentifierChars() {
                UUID first = UUID.randomUUID();
                UUID second = UUID.randomUUID();
                String firstKey = InboxDialogScreen.selectionInputKey(first);
                String secondKey = InboxDialogScreen.selectionInputKey(second);

                assertTrue(firstKey.matches("^[A-Za-z0-9_]+$"), "Invalid dialog input key: " + firstKey);
                assertTrue(secondKey.matches("^[A-Za-z0-9_]+$"), "Invalid dialog input key: " + secondKey);
                assertNotEquals(firstKey, secondKey);
        }

        @Test
        void withFilterSortCycleAndClearWorkAndResetPage() {
                InboxState base = InboxState.initial(SystemMailUser.SYSTEM_USER, 8)
                                .withSearch("gift", InboxFilter.ALL)
                                .withPage(3);
                assertTrue(base.hasActiveSearchOrFilter());

                InboxState filtered = base.withFilter(InboxFilter.UNREAD);
                assertEquals(1, filtered.page());
                assertEquals("gift", filtered.searchText());
                assertEquals(InboxFilter.UNREAD, filtered.filter());
                assertEquals(MailSort.NEWEST_FIRST, filtered.sort());

                InboxState oldest = filtered.withPage(2).nextSort();
                assertEquals(1, oldest.page());
                assertEquals(MailSort.OLDEST_FIRST, oldest.sort());
                assertEquals(MailSort.OLDEST_FIRST, oldest.toQuery().sort());

                InboxState unreadFirst = oldest.nextSort();
                assertEquals(MailSort.UNREAD_FIRST, unreadFirst.sort());

                InboxState wrapped = unreadFirst.nextSort();
                assertEquals(MailSort.NEWEST_FIRST, wrapped.sort());

                InboxState cleared = wrapped.withPage(4).clearSearchAndFilter();
                assertEquals(1, cleared.page());
                assertEquals("", cleared.searchText());
                assertEquals(InboxFilter.ALL, cleared.filter());
                assertFalse(cleared.hasActiveSearchOrFilter());
        }
}
