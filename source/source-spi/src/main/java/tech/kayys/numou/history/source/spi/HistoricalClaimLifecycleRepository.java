package tech.kayys.numou.history.source.spi;

import tech.kayys.numou.history.source.domain.HistoricalClaimId;
import tech.kayys.numou.history.source.domain.HistoricalClaimAssertion;
import tech.kayys.numou.history.source.domain.HistoricalClaimRevision;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Append-only claim lifecycle persistence. Implementations must enforce tenant isolation and revision fencing. */
public interface HistoricalClaimLifecycleRepository {
    Optional<HistoricalClaimRevision> findLatestClaimRevision(UUID tenantId, HistoricalClaimId claimId);
    /** Returns the latest revision recorded at or before the supplied record-time instant. */
    Optional<HistoricalClaimRevision> findClaimRevisionAsOf(UUID tenantId, HistoricalClaimId claimId, java.time.Instant recordedAt);
    boolean appendClaimAssertion(UUID tenantId, HistoricalClaimAssertion assertion);
    Optional<HistoricalClaimAssertion> findClaimAssertion(UUID tenantId, HistoricalClaimId claimId, long claimRevision);
    List<HistoricalClaimRevision> listClaimRevisions(UUID tenantId, HistoricalClaimId claimId, int limit);
    boolean appendClaimRevision(UUID tenantId, HistoricalClaimRevision revision, long expectedRevision);
    /** True only when at least one supporting evidence item has an ACCEPT review for this claim revision. */
    boolean hasAcceptedSupportingEvidence(UUID tenantId, HistoricalClaimId claimId, long claimRevision);
}
