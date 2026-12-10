package tech.kayys.numou.history.source.domain;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ClaimEvidenceReviewTest {
    @Test void reviewRequiresExactClaimRevisionAndAttribution() {
        var evidenceId = UUID.randomUUID();
        var claimId = HistoricalClaimId.generate();
        var now = Instant.parse("2026-12-10T00:00:00Z");
        assertThrows(IllegalArgumentException.class, () -> ClaimEvidenceReview.create(
                evidenceId, claimId, 0, EvidenceReviewDecision.ACCEPT, "Supported", "actor:editor", now));
        assertThrows(IllegalArgumentException.class, () -> ClaimEvidenceReview.create(
                evidenceId, claimId, 1, EvidenceReviewDecision.ACCEPT, " ", "actor:editor", now));
        var review = ClaimEvidenceReview.create(evidenceId, claimId, 2,
                EvidenceReviewDecision.REQUEST_CHANGES, "Need a better source locator.", "actor:editor", now);
        assertEquals(claimId, review.claimId());
        assertEquals(2, review.claimRevision());
    }
}
