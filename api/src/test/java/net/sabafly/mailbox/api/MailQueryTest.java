package net.sabafly.mailbox.api;

import net.kyori.adventure.key.Key;
import net.sabafly.mailbox.api.model.MailMetadataKeys;
import net.sabafly.mailbox.api.query.AttachmentFilter;
import net.sabafly.mailbox.api.query.CodFilter;
import net.sabafly.mailbox.api.query.MailQuery;
import net.sabafly.mailbox.api.query.MailSort;
import net.sabafly.mailbox.api.query.MetadataFilter;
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
        assertTrue(query.metadataFilters().isEmpty());
    }

    @Test
    void metadataFiltersWorkIncludingReservedKeysAndLegacyConstructors() {
        Key customKey = Key.key("shop", "order_id");
        MailQuery filtered = MailQuery.builder()
                .hasMetadata(customKey)
                .metadataEquals(MailMetadataKeys.SOURCE, MailMetadataKeys.SOURCE_API)
                .build();

        assertEquals(2, filtered.metadataFilters().size());
        assertEquals(MetadataFilter.hasKey(customKey), filtered.metadataFilters().get(0));
        assertTrue(filtered.metadataFilters().get(0).isKeyPresenceOnly());
        assertEquals(
                MetadataFilter.equalsValue(MailMetadataKeys.SOURCE, MailMetadataKeys.SOURCE_API),
                filtered.metadataFilters().get(1));
        assertFalse(filtered.metadataFilters().get(1).isKeyPresenceOnly());

        MailQuery legacy6 = new MailQuery(null, ReadFilter.ALL, AttachmentFilter.ALL, MailSort.NEWEST_FIRST, 1, 10);
        MailQuery legacy7 = new MailQuery(null, ReadFilter.ALL, AttachmentFilter.ALL, MailSort.NEWEST_FIRST, 1, 10,
                CodFilter.ALL);
        assertTrue(legacy6.metadataFilters().isEmpty());
        assertTrue(legacy7.metadataFilters().isEmpty());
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
