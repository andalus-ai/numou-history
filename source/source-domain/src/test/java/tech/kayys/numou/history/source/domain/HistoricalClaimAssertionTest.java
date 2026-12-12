package tech.kayys.numou.history.source.domain;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.history.chronology.domain.*;

import static org.junit.jupiter.api.Assertions.*;

class HistoricalClaimAssertionTest {
    private final HistoricalClaimId claimId = HistoricalClaimId.generate();

    @Test
    void createsEntityRelationshipAssertionWithHistoricalValidity() {
        var validity = new HistoricalDateRange(
                HistoricalDate.year(1200, GregorianCalendarDateConverter.ID),
                HistoricalDate.year(1210, GregorianCalendarDateConverter.ID));
        var assertion = new HistoricalClaimAssertion(claimId, 3, "PERSON", "person-1",
                "HELD_OFFICE", HistoricalClaimObjectKind.ENTITY_REFERENCE,
                "office:governor", null, validity);

        assertEquals(3, assertion.claimRevision());
        assertEquals("HELD_OFFICE", assertion.predicateCode());
        assertEquals(validity, assertion.validDuring());
    }

    @Test
    void createsLiteralAssertionWithoutEntityReference() {
        var assertion = new HistoricalClaimAssertion(claimId, 1, "EVENT", "event-1",
                "CASUALTY_ESTIMATE", HistoricalClaimObjectKind.LITERAL,
                null, "approximately 500", null);

        assertEquals("approximately 500", assertion.objectValue());
        assertNull(assertion.validDuring());
    }

    @Test
    void rejectsAmbiguousObjectShape() {
        assertThrows(IllegalArgumentException.class, () -> new HistoricalClaimAssertion(
                claimId, 1, "PERSON", "p-1", "HELD_OFFICE",
                HistoricalClaimObjectKind.ENTITY_REFERENCE, "office:1", "Governor", null));
        assertThrows(IllegalArgumentException.class, () -> new HistoricalClaimAssertion(
                claimId, 1, "PERSON", "p-1", "HELD_OFFICE",
                HistoricalClaimObjectKind.LITERAL, null, null, null));
    }

    @Test
    void rejectsUnstablePredicateCodes() {
        assertThrows(IllegalArgumentException.class, () -> new HistoricalClaimAssertion(
                claimId, 1, "PERSON", "p-1", "held office",
                HistoricalClaimObjectKind.LITERAL, null, "Governor", null));
    }

    @Test
    void preservesCalendarAndPartialDatePrecision() {
        var start = HistoricalDate.year(1200, JulianCalendarDateConverter.ID);
        var end = HistoricalDate.month(1205, 4, JulianCalendarDateConverter.ID);
        var assertion = new HistoricalClaimAssertion(claimId, 2, "POLITY", "polity-1",
                "CONTROLLED", HistoricalClaimObjectKind.ENTITY_REFERENCE,
                "place:1", null, new HistoricalDateRange(start, end));

        assertEquals(DatePrecision.YEAR, assertion.validDuring().from().precision());
        assertEquals(DatePrecision.MONTH, assertion.validDuring().through().precision());
        assertEquals(JulianCalendarDateConverter.ID, assertion.validDuring().calendarSystem());
    }
}
