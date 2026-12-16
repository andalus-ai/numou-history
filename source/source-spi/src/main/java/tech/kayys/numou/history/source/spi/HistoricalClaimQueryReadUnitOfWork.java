package tech.kayys.numou.history.source.spi;

import tech.kayys.numou.history.source.domain.HistoricalClaimId;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * Executes claim selection and evidence provenance hydration in one tenant-scoped,
 * repeatable-read snapshot. The callback must not retain the session after returning.
 */
public interface HistoricalClaimQueryReadUnitOfWork {
    <T> T execute(UUID tenantId, Function<Session, T> work);

    interface Session {
        List<HistoricalClaimQueryHit> search(HistoricalClaimQuery query);
        List<HistoricalClaimEvidenceProvenance> findEvidenceProvenance(
                HistoricalClaimId claimId, long claimRevision, int limit);
    }
}
