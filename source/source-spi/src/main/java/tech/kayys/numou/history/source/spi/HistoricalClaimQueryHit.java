package tech.kayys.numou.history.source.spi;

import tech.kayys.numou.history.source.domain.HistoricalClaim;
import tech.kayys.numou.history.source.domain.HistoricalClaimRevision;
import java.util.Objects;

/** A claim and the exact immutable revision selected by the query. */
public record HistoricalClaimQueryHit(HistoricalClaim claim, HistoricalClaimRevision revision) {
    public HistoricalClaimQueryHit {
        Objects.requireNonNull(claim, "claim");
        Objects.requireNonNull(revision, "revision");
        if (!claim.id().equals(revision.claimId()) || claim.revision() != revision.revision())
            throw new IllegalArgumentException("claim and selected revision identities must match");
    }
}
