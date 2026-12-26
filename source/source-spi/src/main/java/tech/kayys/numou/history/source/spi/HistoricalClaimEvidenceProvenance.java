package tech.kayys.numou.history.source.spi;

import tech.kayys.numou.history.source.domain.*;
import java.util.Objects;

/** Evidence linked to the exact immutable source edition it cites, with the latest review for one claim revision. */
public record HistoricalClaimEvidenceProvenance(
        ClaimEvidence evidence, HistoricalSource sourceRevision, ClaimEvidenceReview latestReview) {
    public HistoricalClaimEvidenceProvenance {
        Objects.requireNonNull(evidence, "evidence");
        Objects.requireNonNull(sourceRevision, "sourceRevision");
        if (!evidence.sourceId().equals(sourceRevision.id())
                || evidence.sourceRevision() != sourceRevision.revision())
            throw new IllegalArgumentException("evidence must resolve to its pinned source revision");
        if (latestReview != null && (!latestReview.evidenceId().equals(evidence.id())
                || !latestReview.claimId().equals(evidence.claimId())))
            throw new IllegalArgumentException("review must belong to the evidence and claim");
    }
}
