package tech.kayys.numou.history.chronology.domain;

import java.util.Objects;

/**
 * Immutable civil-calendar reform rule for one jurisdiction and effective
 * chronology. The final Julian label and first Gregorian label must denote
 * consecutive absolute days; labels between them are skipped by the reform.
 *
 * <p>This is intentionally data, not a universal historical assertion. A
 * jurisdiction may have multiple reforms over time; model each chronology
 * segment explicitly rather than changing the meaning of a global calendar.</p>
 */
public record CalendarReformPolicy(
        CalendarSystemId calendarSystem,
        String jurisdiction,
        HistoricalDate lastJulianDate,
        HistoricalDate firstGregorianDate) {

    public CalendarReformPolicy {
        Objects.requireNonNull(calendarSystem, "Reformed calendar id is required");
        Objects.requireNonNull(lastJulianDate, "Last Julian date is required");
        Objects.requireNonNull(firstGregorianDate, "First Gregorian date is required");
        jurisdiction = Objects.requireNonNull(jurisdiction, "Jurisdiction is required").trim();
        if (jurisdiction.isEmpty() || jurisdiction.length() > 128) {
            throw new IllegalArgumentException("Jurisdiction must contain 1..128 characters");
        }
        if (!JulianCalendarDateConverter.ID.equals(lastJulianDate.calendarSystem())
                || lastJulianDate.precision() != DatePrecision.DAY) {
            throw new IllegalArgumentException("Reform boundary must end with an exact Julian day");
        }
        if (!GregorianCalendarDateConverter.ID.equals(firstGregorianianCalendar(firstGregorianDate))) {
            throw new IllegalArgumentException("Reform boundary must begin with an exact Gregorian day");
        }
        if (firstGregorianDate.precision() != DatePrecision.DAY) {
            throw new IllegalArgumentException("Reform boundary must begin with an exact Gregorian day");
        }
        long lastDay = JulianCalendarDateConverter.toDayNumber(
                lastJulianDate.astronomicalYear(), lastJulianDate.month(), lastJulianDate.day());
        long firstDay = GregorianCalendarDateConverter.toDayNumber(
                firstGregorianDate.astronomicalYear(), firstGregorianDate.month(), firstGregorianDate.day());
        if (Math.addExact(lastDay, 1L) != firstDay) {
            throw new IllegalArgumentException("Julian and Gregorian reform boundary dates must be consecutive absolute days");
        }
        if (compareLabels(lastJulianDate, firstGregorianDate) >= 0) {
            throw new IllegalArgumentException("First Gregorian label must follow the last Julian label");
        }
    }

    private static CalendarSystemId firstGregorianianCalendar(HistoricalDate date) {
        return date.calendarSystem();
    }

    static int compareLabels(HistoricalDate left, HistoricalDate right) {
        int year = Long.compare(left.astronomicalYear(), right.astronomicalYear());
        if (year != 0) return year;
        int month = Integer.compare(left.month(), right.month());
        if (month != 0) return month;
        return Integer.compare(left.day(), right.day());
    }
}
