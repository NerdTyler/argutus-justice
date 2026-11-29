package com.argutus.justice.logic;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Audit sweep 1.1.1 (MED-14): the Justice day boundary is the
 * scheduler's — America/Detroit, rolling at the 04:00 reset — not the
 * old UTC epoch-day (which rolled term days at 19:00–20:00 Detroit).
 */
class DayMathTest {

    private static final ZoneId DETROIT = ZoneId.of("America/Detroit");
    private static final LocalTime RESET = LocalTime.of(4, 0);

    private static long millis(int y, int mo, int d, int h, int mi) {
        return ZonedDateTime.of(y, mo, d, h, mi, 0, 0, DETROIT).toInstant().toEpochMilli();
    }

    private static long day(int y, int mo, int d) {
        return LocalDate.of(y, mo, d).toEpochDay();
    }

    @Test void beforeResetBelongsToPreviousDay() {
        // 03:59 Detroit on Nov 28 is still the Nov 27 Justice day.
        assertEquals(day(2026, 11, 27), DayMath.epochDayAt(millis(2026, 11, 28, 3, 59), DETROIT, RESET));
        // Midnight exactly is also before the reset.
        assertEquals(day(2026, 11, 27), DayMath.epochDayAt(millis(2026, 11, 28, 0, 0), DETROIT, RESET));
    }

    @Test void atAndAfterResetIsTheNewDay() {
        assertEquals(day(2026, 11, 28), DayMath.epochDayAt(millis(2026, 11, 28, 4, 0), DETROIT, RESET));
        assertEquals(day(2026, 11, 28), DayMath.epochDayAt(millis(2026, 11, 28, 23, 59), DETROIT, RESET));
    }

    @Test void oldUtcSkewIsGone() {
        // 19:30 Detroit Nov 28 = 00:30 UTC Nov 29: the OLD today()
        // (UTC epoch-day) already called this Nov 29; the Justice day
        // must still be Nov 28.
        long m = millis(2026, 11, 28, 19, 30);
        assertEquals(day(2026, 11, 29), m / 86_400_000L); // documents the old skew
        assertEquals(day(2026, 11, 28), DayMath.epochDayAt(m, DETROIT, RESET));
    }

    @Test void dstSpringForwardStillRollsAtReset() {
        // 2026-03-08: clocks jump 02:00 -> 03:00 EDT. 03:30 local is
        // before the 04:00 reset (previous day); 04:00 is the new day.
        assertEquals(day(2026, 3, 7), DayMath.epochDayAt(millis(2026, 3, 8, 3, 30), DETROIT, RESET));
        assertEquals(day(2026, 3, 8), DayMath.epochDayAt(millis(2026, 3, 8, 4, 0), DETROIT, RESET));
    }

    @Test void dstFallBackStillRollsAtReset() {
        // 2026-11-01: 01:30 happens twice; both occurrences are before
        // the reset and belong to Oct 31's Justice day.
        long first130 = ZonedDateTime.of(2026, 11, 1, 1, 30, 0, 0, DETROIT).toInstant().toEpochMilli();
        long second130 = first130 + 3_600_000L;
        assertEquals(day(2026, 10, 31), DayMath.epochDayAt(first130, DETROIT, RESET));
        assertEquals(day(2026, 10, 31), DayMath.epochDayAt(second130, DETROIT, RESET));
        assertEquals(day(2026, 11, 1), DayMath.epochDayAt(millis(2026, 11, 1, 4, 0), DETROIT, RESET));
    }

    @Test void consecutiveDaysDifferByOneAcrossTheReset() {
        long before = DayMath.epochDayAt(millis(2026, 11, 28, 3, 59), DETROIT, RESET);
        long after = DayMath.epochDayAt(millis(2026, 11, 28, 4, 0), DETROIT, RESET);
        assertEquals(1, after - before);
    }
}
