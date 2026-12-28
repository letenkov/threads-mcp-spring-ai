package ru.letenkov.threadsmcp.client;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.util.Locale;

final class RetryAfter {
    private static final int FALLBACK_SECONDS = 60;
    private static final DateTimeFormatter HTTP_DATE =
            utc(new DateTimeFormatterBuilder().appendPattern("EEE, dd MMM uuuu HH:mm:ss 'GMT'"));
    private static final DateTimeFormatter ASCTIME = utc(new DateTimeFormatterBuilder()
            .appendPattern("EEE MMM ")
            .padNext(2)
            .appendValue(ChronoField.DAY_OF_MONTH)
            .appendPattern(" HH:mm:ss uuuu"));

    private RetryAfter() {}

    static int seconds(String header, Clock clock) {
        if (header == null || header.isBlank()) {
            return FALLBACK_SECONDS;
        }
        String value = header.strip();
        try {
            if (value.chars().allMatch(c -> c >= '0' && c <= '9')) {
                int seconds = Integer.parseInt(value);
                return seconds > 0 ? seconds : FALLBACK_SECONDS;
            }
            Instant now = clock.instant();
            Instant deadline = parseDate(value, now);
            // HTTP dates have whole-second precision. Subtracting epoch seconds rounds the wait up.
            long seconds = deadline.getEpochSecond() - now.getEpochSecond();
            return seconds > 0 && seconds <= Integer.MAX_VALUE ? (int) seconds : FALLBACK_SECONDS;
        } catch (NumberFormatException | DateTimeParseException ignored) {
            return FALLBACK_SECONDS;
        }
    }

    // RFC 9110 section 5.6.7 also permits two legacy HTTP date formats.
    private static Instant parseDate(String value, Instant now) {
        int comma = value.indexOf(',');
        if (comma == 3) {
            return HTTP_DATE.parse(value, Instant::from);
        }
        if (comma < 0) {
            return ASCTIME.parse(value, Instant::from);
        }
        int firstYear = now.atZone(ZoneOffset.UTC).getYear() - 49;
        var rfc850 = utc(new DateTimeFormatterBuilder()
                .appendPattern("EEEE, dd-MMM-")
                .appendValueReduced(ChronoField.YEAR, 2, 2, firstYear)
                .appendPattern(" HH:mm:ss 'GMT'"));
        return rfc850.parse(value, Instant::from);
    }

    private static DateTimeFormatter utc(DateTimeFormatterBuilder builder) {
        return builder.toFormatter(Locale.US)
                .withResolverStyle(ResolverStyle.STRICT)
                .withZone(ZoneOffset.UTC);
    }
}
