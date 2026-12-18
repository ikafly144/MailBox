package net.sabafly.mailbox.common.utils;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class DateUtilsTest {

    private static final String FORMAT = "yyyy/MM/dd HH:mm";

    @Test
    void parseDurationSupportsSingleAndCompoundUnitsAndRejectsInvalid() {
        assertEquals(Optional.of(Duration.ofDays(7)), DateUtils.parseDuration("7d"));
        assertEquals(Optional.of(Duration.ofHours(24)), DateUtils.parseDuration("24h"));
        assertEquals(Optional.of(Duration.ofDays(1).plusHours(12).plusMinutes(30).plusSeconds(15)),
                DateUtils.parseDuration("1d 12h 30m 15s"));
        assertEquals(Optional.of(Duration.ofMinutes(45)), DateUtils.parseDuration("45M"));

        assertTrue(DateUtils.parseDuration(null).isEmpty());
        assertTrue(DateUtils.parseDuration("").isEmpty());
        assertTrue(DateUtils.parseDuration("   ").isEmpty());
        assertTrue(DateUtils.parseDuration("0d").isEmpty());
        assertTrue(DateUtils.parseDuration("-5h").isEmpty());
        assertTrue(DateUtils.parseDuration("7w").isEmpty());
        assertTrue(DateUtils.parseDuration("abc").isEmpty());
        assertTrue(DateUtils.parseDuration("10").isEmpty());
    }

    @Test
    void formatDurationRoundTripsCleanly() {
        Duration compound = Duration.ofDays(2).plusHours(5).plusMinutes(10).plusSeconds(3);
        String formatted = DateUtils.formatDuration(compound);
        assertEquals("2d5h10m3s", formatted);
        assertEquals(Optional.of(compound), DateUtils.parseDuration(formatted));

        assertEquals("7d", DateUtils.formatDuration(Duration.ofDays(7)));
        assertEquals("0s", DateUtils.formatDuration(Duration.ZERO));
    }

    @Test
    void parseEndAtHandlesBlankDurationDatetimeAndErrors() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 15, 9, 0, 0);

        assertNull(DateUtils.parseEndAt(null, now, FORMAT, 9));
        assertNull(DateUtils.parseEndAt("   ", now, FORMAT, 9));

        assertEquals(now.plusDays(7), DateUtils.parseEndAt("7d", now, FORMAT, 9));
        assertEquals(now.plusHours(12).plusMinutes(30), DateUtils.parseEndAt("12h30m", now, FORMAT, 9));

        LocalDateTime absolute = DateUtils.parseEndAt("2026/12/31 23:59", now, FORMAT, 9);
        assertEquals(LocalDateTime.of(2026, 12, 31, 23, 59), absolute);

        assertThrows(IllegalArgumentException.class,
                () -> DateUtils.parseEndAt("not-a-valid-date", now, FORMAT, 9));
        assertThrows(IllegalArgumentException.class,
                () -> DateUtils.parseEndAt("9223372036854775807s", now, FORMAT, 9));
    }
}
