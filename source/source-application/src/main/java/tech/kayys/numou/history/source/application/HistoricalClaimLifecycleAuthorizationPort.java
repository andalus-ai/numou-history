package tech.kayys.numou.history.source.application;

import tech.kayys.numou.history.source.domain.HistoricalClaimId;
import java.util.UUID;

/** Host-owned actor authorization for claim editorial actions. */
public interface HistoricalClaimLifecycleAuthorizationPort {
    void requireCanReadClaim(UUID tenantId, HistoricalClaimId claimId);
    void requireCanReviseClaim(UUID tenantId, HistoricalClaimId claimId, String actorRef);
    void requireCanReviewClaim(UUID tenantId, HistoricalClaimId claimId, String actorRef);
    void requireCanSupersedeClaim(UUID tenantId, HistoricalClaimId claimId, HistoricalClaimId replacementId, String actorRef);
}
