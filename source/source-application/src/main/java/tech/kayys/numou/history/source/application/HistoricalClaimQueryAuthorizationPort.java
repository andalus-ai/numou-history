package tech.kayys.numou.history.source.application;

import tech.kayys.numou.history.source.domain.HistoricalClaimId;
import java.util.UUID;

/** Host-owned authorization for discovery and individual claim visibility. */
public interface HistoricalClaimQueryAuthorizationPort {
    void requireCanSearchClaims(UUID tenantId);
    void requireCanReadClaim(UUID tenantId, HistoricalClaimId claimId);
}
