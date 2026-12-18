package net.sabafly.mailbox.common.utils;

import net.sabafly.mailbox.common.MailBox;
import net.sabafly.mailbox.common.configuration.Config;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@NullMarked
public class DateUtils {

    private static final Pattern DURATION_TOKEN = Pattern.compile("(\\d+)([dhms])");
    private static final Pattern DURATION_FULL = Pattern.compile("^(?:\\d+[dhms])+$");

    public static String format(LocalDateTime time) {
        Config.MailConfig mailConfig = MailBox.tryConfig()
                .map(c -> c.mail)
                .orElseGet(Config.MailConfig::new);
        return time.atOffset(ZoneOffset.ofHours(mailConfig.zoneOffset))
                .format(DateTimeFormatter.ofPattern(mailConfig.dateFormat));
    }

    public static String format(LocalDateTime time, String dateFormat, int zoneOffsetHours) {
        return time.atOffset(ZoneOffset.ofHours(zoneOffsetHours))
                .format(DateTimeFormatter.ofPattern(dateFormat));
    }

    public static LocalDateTime parse(String time) {
        Config.MailConfig mailConfig = MailBox.tryConfig()
                .map(c -> c.mail)
                .orElseGet(Config.MailConfig::new);
        return parse(time, mailConfig.dateFormat, mailConfig.zoneOffset);
    }

    public static LocalDateTime parse(String time, String dateFormat, int zoneOffsetHours) {
        return LocalDateTime.parse(time.trim(), DateTimeFormatter.ofPattern(dateFormat)
                .withZone(ZoneOffset.ofHours(zoneOffsetHours)));
    }

    /**
     * Parses a strict positive duration string such as {@code 7d}, {@code 24h},
     * {@code 1d12h30m}, or {@code 45s}.
     */
    public static Optional<Duration> parseDuration(@Nullable String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String normalized = raw.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || !DURATION_FULL.matcher(normalized).matches()) {
            return Optional.empty();
        }
        long totalSeconds = 0L;
        Matcher matcher = DURATION_TOKEN.matcher(normalized);
        while (matcher.find()) {
            long value;
            try {
                value = Long.parseLong(matcher.group(1));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
            char unit = matcher.group(2).charAt(0);
            long multiplier = switch (unit) {
                case 'd' -> 86_400L;
                case 'h' -> 3_600L;
                case 'm' -> 60L;
                case 's' -> 1L;
                default -> 0L;
            };
            try {
                totalSeconds = Math.addExact(totalSeconds, Math.multiplyExact(value, multiplier));
            } catch (ArithmeticException e) {
                return Optional.empty();
            }
        }
        return totalSeconds > 0L ? Optional.of(Duration.ofSeconds(totalSeconds)) : Optional.empty();
    }

    /**
     * Formats a duration into a compact string accepted by {@link #parseDuration(String)}.
     */
    public static String formatDuration(Duration duration) {
        long seconds = Math.max(0L, duration.getSeconds());
        if (seconds == 0L) {
            return "0s";
        }
        long days = seconds / 86_400L;
        seconds %= 86_400L;
        long hours = seconds / 3_600L;
        seconds %= 3_600L;
        long minutes = seconds / 60L;
        seconds %= 60L;
        StringBuilder sb = new StringBuilder();
        if (days > 0) {
            sb.append(days).append('d');
        }
        if (hours > 0) {
            sb.append(hours).append('h');
        }
        if (minutes > 0) {
            sb.append(minutes).append('m');
        }
        if (seconds > 0) {
            sb.append(seconds).append('s');
        }
        return sb.toString();
    }

    /**
     * Parses an announcement end time from either a relative duration (e.g.
     * {@code 7d}, {@code 12h30m}) or an absolute date-time formatted according
     * to {@code dateFormat}. Returns {@code null} when {@code raw} is blank.
     *
     * @throws IllegalArgumentException if {@code raw} is neither a valid
     *                                  duration nor a valid date-time
     */
    public static @Nullable LocalDateTime parseEndAt(
            @Nullable String raw,
            LocalDateTime now,
            String dateFormat,
            int zoneOffsetHours) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        Optional<Duration> duration = parseDuration(trimmed);
        if (duration.isPresent()) {
            try {
                return now.plus(duration.get());
            } catch (DateTimeException | ArithmeticException e) {
                throw new IllegalArgumentException(
                        "Duration overflows supported date-time range: '" + trimmed + "'", e);
            }
        }
        try {
            return parse(trimmed, dateFormat, zoneOffsetHours);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(
                    "Invalid duration or date-time: '" + trimmed + "' (expected e.g. 7d, 24h, or " + dateFormat + ")",
                    e);
        }
    }

    public static @Nullable LocalDateTime parseEndAt(@Nullable String raw, LocalDateTime now) {
        Config.MailConfig mailConfig = MailBox.tryConfig()
                .map(c -> c.mail)
                .orElseGet(Config.MailConfig::new);
        return parseEndAt(raw, now, mailConfig.dateFormat, mailConfig.zoneOffset);
    }
}
