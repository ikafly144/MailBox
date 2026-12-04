package net.sabafly.mailbox.api;

import net.sabafly.mailbox.api.query.AttachmentFilter;
import net.sabafly.mailbox.api.query.CodFilter;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.MailSort;
import net.sabafly.mailbox.api.query.Page;
import net.sabafly.mailbox.api.query.ReadFilter;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MailQueryTest {

    @Test
    void defaultQueryHasExpectedDefaults() {
        MailQuery query = MailQuery.defaultQuery();
        assertNull(query.searchText());
        assertEquals(ReadFilter.ALL, query.readFilter());
        assertEquals(AttachmentFilter.ALL, query.attachmentFilter());
        assertEquals(CodFilter.ALL, query.codFilter());
        assertEquals(MailSort.NEWEST_FIRST, query.sort());
        assertEquals(1, query.page());
        assertEquals(MailQuery.DEFAULT_PAGE_SIZE, query.pageSize());
    }

    @Test
    void searchTextIsTrimmedAndBlankBecomesNull() {
        assertNull(MailQuery.builder().searchText("   \t\n  ").build().searchText());
        assertEquals("reward", MailQuery.builder().searchText("  reward  ").build().searchText());
        assertEquals(CodFilter.PENDING, MailQuery.builder().codFilter(CodFilter.PENDING).build().codFilter());
    }

    @Test
    void rejectsInvalidPageOrPageSize() {
        assertThrows(IllegalArgumentException.class, () -> MailQuery.builder().page(0).build());
        assertThrows(IllegalArgumentException.class, () -> MailQuery.builder().page(-1).build());
        assertThrows(IllegalArgumentException.class, () -> MailQuery.builder().pageSize(0).build());
    }

    @Test
    void pagePaginationCalculationsAreAccurate() {
        Page<String> empty = new Page<>(List.of(), 1, 8, 0);
        assertEquals(1, empty.totalPages());
        assertFalse(empty.hasNext());
        assertFalse(empty.hasPrevious());
        assertTrue(empty.isEmpty());

        Page<String> middle = new Page<>(List.of("a", "b"), 2, 8, 25);
        assertEquals(4, middle.totalPages());
        assertTrue(middle.hasNext());
        assertTrue(middle.hasPrevious());
        assertFalse(middle.isEmpty());

        Page<String> last = new Page<>(List.of("z"), 4, 8, 25);
        assertFalse(last.hasNext());
        assertTrue(last.hasPrevious());
    }
}
