package tech.kayys.numou.history.source.spi;

import tech.kayys.numou.history.source.domain.HistoricalClaimId;
import java.util.List;
import java.util.UUID;

/** Reads immutable evidence and the exact source editions cited by a selected claim revision. */
public interface HistoricalClaimProvenanceRepository {
    List<HistoricalClaimEvidenceProvenance> findEvidenceProvenance(
            UUID tenantId, HistoricalClaimId claimId, long claimRevision, int limit);
}
