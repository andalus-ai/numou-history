package tech.kayys.numou.history.source.spi;

import tech.kayys.numou.history.source.domain.HistoricalClaim;
import tech.kayys.numou.history.source.domain.HistoricalClaimRevision;
import java.util.List;
import java.util.Objects;

/** A claim, its exact selected revision, and evidence pinned to immutable source revisions. */
public record HistoricalClaimQueryHit(
        HistoricalClaim claim, HistoricalClaimRevision revision,
        List<HistoricalClaimEvidenceProvenance> provenance) {
    public HistoricalClaimQueryHit(HistoricalClaim claim, HistoricalClaimRevision revision) {
        this(claim, revision, List.of());
    }
    public HistoricalClaimQueryHit {
        Objects.requireNonNull(claim, "claim");
        Objects.requireNonNull(revision, "revision");
        provenance = List.copyOf(Objects.requireNonNull(provenance, "provenance"));
        if (!claim.id().equals(revision.claimId()) || claim.revision() != revision.revision())
            throw new IllegalArgumentException("claim and selected revision identities must match");
        for (var item : provenance) {
            if (!item.evidence().claimId().equals(claim.id()))
                throw new IllegalArgumentException("provenance must belong to the selected claim");
        }
    }
}
