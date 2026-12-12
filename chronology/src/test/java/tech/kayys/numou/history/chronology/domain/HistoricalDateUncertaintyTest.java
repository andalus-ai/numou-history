package tech.kayys.numou.history.chronology.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HistoricalDateUncertaintyTest {
    private static final CalendarSystemId GREGORIAN = GregorianCalendarDateConverter.ID;
    private static final HistoricalChronology CHRONOLOGY = HistoricalChronology.standard();

    @Test
    void representsCircaDateWithExplicitInclusiveBounds() {
        HistoricalDateUncertainty circa = new HistoricalDateUncertainty(
                HistoricalDate.year(1190, GREGORIAN),
                HistoricalDate.year(1210, GREGORIAN),
                "circa 1200 CE");

        assertFalse(circa.isExactNominalDate());
        assertEquals("circa 1200 CE", circa.originalExpression());
        assertEquals(1190, circa.earliestPossible().astronomicalYear());
        assertEquals(1210, circa.latestPossible().astronomicalYear());
    }

    @Test
    void exactFactoryDoesNotInventAnUncertaintyWindow() {
        HistoricalDate exact = HistoricalDate.day(1066, 10, 14, GREGORIAN);
        HistoricalDateUncertainty uncertainty = HistoricalDateUncertainty.exact(exact);

        assertTrue(uncertainty.isExactNominalDate());
        assertEquals(exact, uncertainty.earliestPossible());
        assertEquals(exact, uncertainty.latestPossible());
    }

    @Test
    void approximateDateCannotBeWrappedAsExactUncertainty() {
        HistoricalDate approximate = HistoricalDate.year(1200, GREGORIAN).asApproximate("c. 1200 CE");
        assertThrows(IllegalArgumentException.class, () -> HistoricalDateUncertainty.exact(approximate));
        assertThrows(IllegalArgumentException.class,
                () -> new HistoricalDateUncertainty(approximate, approximate, "c. 1200 CE"));
    }

    @Test
    void rejectsReversedUncertaintyBounds() {
        assertThrows(IllegalArgumentException.class, () -> new HistoricalDateUncertainty(
                HistoricalDate.year(1210, GREGORIAN),
                HistoricalDate.year(1190, GREGORIAN),
                "circa 1200 CE"));
    }

    @Test
    void rejectsMixedCalendarEndpoints() {
        assertThrows(IllegalArgumentException.class, () -> new HistoricalDateUncertainty(
                HistoricalDate.year(1190, GREGORIAN),
                HistoricalDate.year(1210, JulianCalendarDateConverter.ID),
                "circa 1200"));
    }

    @Test
    void distinguishesDefinitelyBeforeFromPossibleOverlap() {
        HistoricalDateUncertainty circa = new HistoricalDateUncertainty(
                HistoricalDate.year(1190, GREGORIAN),
                HistoricalDate.year(1210, GREGORIAN), "c. 1200");
        HistoricalDateUncertainty later = HistoricalDateUncertainty.exact(
                HistoricalDate.year(1220, GREGORIAN));
        HistoricalDateUncertainty inside = HistoricalDateUncertainty.exact(
                HistoricalDate.year(1205, GREGORIAN));

        assertEquals(UncertainTemporalRelation.DEFINITELY_BEFORE,
                CHRONOLOGY.compare(circa, later).orElseThrow());
        assertEquals(UncertainTemporalRelation.POSSIBLY_OVERLAPS,
                CHRONOLOGY.compare(circa, inside).orElseThrow());
        assertEquals(UncertainTemporalRelation.DEFINITELY_AFTER,
                CHRONOLOGY.compare(later, circa).orElseThrow());
    }

    @Test
    void samePossibleIntervalIsNotConfusedWithAnExactDate() {
        HistoricalDateUncertainty first = new HistoricalDateUncertainty(
                HistoricalDate.year(1190, GREGORIAN),
                HistoricalDate.year(1210, GREGORIAN), "c. 1200");
        HistoricalDateUncertainty second = new HistoricalDateUncertainty(
                HistoricalDate.year(1190, GREGORIAN),
                HistoricalDate.year(1210, GREGORIAN), "circa 1200");

        assertEquals(UncertainTemporalRelation.SAME_POSSIBLE_INTERVAL,
                CHRONOLOGY.compare(first, second).orElseThrow());
    }

    @Test
    void comparesUncertaintyAcrossRegisteredCalendars() {
        HistoricalDateUncertainty gregorian = new HistoricalDateUncertainty(
                HistoricalDate.year(1582, GregorianCalendarDateConverter.ID),
                HistoricalDate.year(1583, GregorianCalendarDateConverter.ID), "1582-1583 Gregorian");
        HistoricalDateUncertainty julian = new HistoricalDateUncertainty(
                HistoricalDate.year(1582, JulianCalendarDateConverter.ID),
                HistoricalDate.year(1583, JulianCalendarDateConverter.ID), "1582-1583 Julian");

        assertEquals(UncertainTemporalRelation.POSSIBLY_OVERLAPS,
                CHRONOLOGY.compare(gregorian, julian).orElseThrow());
    }

    @Test
    void unknownCalendarReturnsEmptyRatherThanGuessing() {
        HistoricalDateUncertainty unknown = HistoricalDateUncertainty.exact(
                HistoricalDate.year(1200, CalendarSystemId.of("hijri")));
        HistoricalDateUncertainty known = HistoricalDateUncertainty.exact(
                HistoricalDate.year(1200, GREGORIAN));

        assertTrue(CHRONOLOGY.compare(unknown, known).isEmpty());
    }

    @Test
    void comparesQuantifiedUncertaintyDirectlyWithExactAndPartialDates() {
        HistoricalDateUncertainty interval = new HistoricalDateUncertainty(
                HistoricalDate.year(1190, GREGORIAN),
                HistoricalDate.year(1210, GREGORIAN), "c. 1200 CE");

        assertEquals(UncertainTemporalRelation.DEFINITELY_BEFORE,
                CHRONOLOGY.compare(interval, HistoricalDate.year(1220, GREGORIAN)).orElseThrow());
        assertEquals(UncertainTemporalRelation.DEFINITELY_BEFORE,
                CHRONOLOGY.compare(HistoricalDate.year(1180, GREGORIAN), interval).orElseThrow());
        assertEquals(UncertainTemporalRelation.POSSIBLY_OVERLAPS,
                CHRONOLOGY.compare(interval, HistoricalDate.month(1205, 6, GREGORIAN)).orElseThrow());
        assertEquals(UncertainTemporalRelation.DEFINITELY_AFTER,
                CHRONOLOGY.compare(HistoricalDate.year(1220, GREGORIAN), interval).orElseThrow());
    }

    @Test
    void convertsQuantifiedYearIntervalAcrossCalendarsWithoutDroppingDays() {
        HistoricalDateUncertainty gregorian = new HistoricalDateUncertainty(
                HistoricalDate.year(1582, GregorianCalendarDateConverter.ID),
                HistoricalDate.year(1583, GregorianCalendarDateConverter.ID),
                "1582-1583 Gregorian");

        HistoricalDateUncertainty julian = CHRONOLOGY.convert(
                gregorian, JulianCalendarDateConverter.ID).orElseThrow();

        assertEquals(JulianCalendarDateConverter.ID, julian.earliestPossible().calendarSystem());
        assertEquals(DatePrecision.DAY, julian.earliestPossible().precision());
        assertEquals(DatePrecision.DAY, julian.latestPossible().precision());
        assertEquals(gregorian.originalExpression(), julian.originalExpression());
        assertEquals(UncertainTemporalRelation.SAME_POSSIBLE_INTERVAL,
                CHRONOLOGY.compare(gregorian, julian).orElseThrow());
    }

    @Test
    void sameCalendarUncertaintyConversionPreservesOriginalPrecision() {
        HistoricalDateUncertainty original = new HistoricalDateUncertainty(
                HistoricalDate.year(1190, GREGORIAN),
                HistoricalDate.year(1210, GREGORIAN), "c. 1200");

        assertSame(original, CHRONOLOGY.convert(original, GREGORIAN).orElseThrow());
    }

    @Test
    void unknownTargetCalendarDoesNotGuessAnUncertaintyConversion() {
        HistoricalDateUncertainty original = HistoricalDateUncertainty.exact(
                HistoricalDate.day(1066, 10, 14, GREGORIAN));
        assertTrue(CHRONOLOGY.convert(original, CalendarSystemId.of("unknown-calendar")).isEmpty());
    }

    @Test
    void rejectsOverlongSourceExpression() {
        assertThrows(IllegalArgumentException.class, () -> new HistoricalDateUncertainty(
                HistoricalDate.year(1190, GREGORIAN),
                HistoricalDate.year(1210, GREGORIAN), "x".repeat(1001)));
    }
}
