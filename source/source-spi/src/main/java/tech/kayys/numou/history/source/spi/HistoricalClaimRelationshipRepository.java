package tech.kayys.numou.history.source.spi;

import tech.kayys.numou.history.source.domain.*;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tenant-scoped append-only persistence for claim relationships and contradiction decisions. */
public interface HistoricalClaimRelationshipRepository {
    boolean appendRelation(UUID tenantId, HistoricalClaimRelation relation);
    Optional<HistoricalClaimRelation> findRelation(UUID tenantId, UUID relationId);
    List<HistoricalClaimRelation> listRelations(UUID tenantId, HistoricalClaimId claimId, int limit);
    boolean appendResolution(UUID tenantId, ClaimContradictionResolution resolution);
    List<ClaimContradictionResolution> listResolutions(UUID tenantId, UUID relationId, int limit);
}
