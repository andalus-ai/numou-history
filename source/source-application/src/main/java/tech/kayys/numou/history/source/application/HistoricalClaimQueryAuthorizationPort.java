package tech.kayys.numou.history.source.application;

import tech.kayys.numou.history.source.domain.HistoricalClaimId;
import tech.kayys.numou.history.source.domain.HistoricalSourceId;
import java.util.UUID;

/** Host-owned authorization for discovery and individual claim/source visibility. */
public interface HistoricalClaimQueryAuthorizationPort {
    void requireCanSearchClaims(UUID tenantId);
    void requireCanReadClaim(UUID tenantId, HistoricalClaimId claimId);
    void requireCanReadSource(UUID tenantId, HistoricalSourceId sourceId);
}
