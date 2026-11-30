package com.argutus.justice.logic;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * The Justice day boundary (SPEC §J13: the daily cycle and every
 * term/expiry it rolls), pure and tested. Audit sweep 1.1.1
 * (MED-14): before 1.1.1, JusticeManager.today() was a UTC epoch-day
 * (currentTimeMillis / 86_400_000) while the daily cycle triggers at
 * America/Detroit 04:00 — so term days, probation and expiry rolled at
 * 19:00–20:00 Detroit instead of at the 04:00 reset. The day is now
 * defined in the scheduler's own zone, incrementing at the reset time:
 * an instant before the reset belongs to the PREVIOUS day.
 */
public final class DayMath {

    private DayMath() {}

    /**
     * The epoch-day (days since 1970-01-01, proleptic) of the Justice
     * day containing {@code epochMillis} in {@code zone}, where the day
     * rolls over at {@code reset} local time rather than midnight.
     */
    public static long epochDayAt(long epochMillis, ZoneId zone, LocalTime reset) {
        ZonedDateTime z = Instant.ofEpochMilli(epochMillis).atZone(zone);
        LocalDate d = z.toLocalDate();
        if (z.toLocalTime().isBefore(reset)) d = d.minusDays(1);
        return d.toEpochDay();
    }
}
