package tech.kayys.numou.history.chronology.domain;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ReformedCalendarDateConverterTest {
    private static final CalendarSystemId ITALY_1582 = CalendarSystemId.of("it.rome.1582");

    private final ReformedCalendarDateConverter converter = new ReformedCalendarDateConverter(
            new CalendarReformPolicy(ITALY_1582, "Rome (1582 reform)",
                    HistoricalDate.day(1582, 10, 4, JulianCalendarDateConverter.ID),
                    HistoricalDate.day(1582, 10, 15, GregorianCalendarDateConverter.ID)));

    @Test
    void mapsLastJulianDayToFirstGregorianDayWithoutAnAbsoluteGap() {
        long lastJulian = converter.toAbsoluteDay(HistoricalDate.day(1582, 10, 4, ITALY_1582)).orElseThrow();
        long firstGregorian = converter.toAbsoluteDay(HistoricalDate.day(1582, 10, 15, ITALY_1582)).orElseThrow();

        assertEquals(1L, firstGregorian - lastJulian);
        assertEquals(HistoricalDate.day(1582, 10, 4, ITALY_1582), converter.fromAbsoluteDay(lastJulian));
        assertEquals(HistoricalDate.day(1582, 10, 15, ITALY_1582), converter.fromAbsoluteDay(firstGregorian));
    }

    @Test
    void rejectsCivilLabelsSkippedByTheReform() {
        assertThrows(IllegalArgumentException.class,
                () -> converter.toAbsoluteDay(HistoricalDate.day(1582, 10, 10, ITALY_1582)));
        AbsoluteDayRange october = converter.toAbsoluteDayBounds(
                HistoricalDate.month(1582, 10, ITALY_1582)).orElseThrow();
        assertEquals(21L, october.lastDay() - october.firstDay() + 1L,
                "October 1582 has 21 extant civil days under this reform policy");
    }

    @Test
    void keepsTheProlepticCalendarsSeparateFromJurisdictionalReform() {
        var chronology = new HistoricalChronology(List.of(
                new GregorianCalendarDateConverter(),
                new JulianCalendarDateConverter(),
                converter));
        assertNotEquals(
                chronology.bounds(HistoricalDate.day(1582, 10, 10, GregorianCalendarDateConverter.ID)).orElseThrow(),
                chronology.bounds(HistoricalDate.day(1582, 10, 10, JulianCalendarDateConverter.ID)).orElseThrow());
    }

    @Test
    void rejectsNonConsecutivePolicyBoundaries() {
        assertThrows(IllegalArgumentException.class, () -> new CalendarReformPolicy(
                ITALY_1582, "Invalid",
                HistoricalDate.day(1582, 10, 3, JulianCalendarDateConverter.ID),
                HistoricalDate.day(1582, 10, 15, GregorianCalendarDateConverter.ID)));
    }
}
