package tech.kayys.numou.history.source.spi;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Executes claim selection and evidence provenance hydration in one tenant-scoped,
 * repeatable-read snapshot. The callback must not retain the session after returning.
 */
public interface HistoricalClaimQueryReadUnitOfWork {
    <T> T execute(UUID tenantId, Function<Session, T> work);

    interface Session {
        /** Highest committed record sequence visible for this tenant in this transaction snapshot. */
        long highWaterMark();
        List<HistoricalClaimQueryHit> search(HistoricalClaimQuery query, long snapshotSequence);
        /** Hydrate evidence for a bounded page in one database round trip; limit is applied per claim. */
        Map<tech.kayys.numou.history.source.domain.HistoricalClaimId, List<HistoricalClaimEvidenceProvenance>>
                findEvidenceProvenance(List<HistoricalClaimQueryHit> claims, int limitPerClaim);
    }
}
