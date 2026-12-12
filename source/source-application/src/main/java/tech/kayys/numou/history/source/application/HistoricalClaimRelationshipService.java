package tech.kayys.numou.history.source.application;

import tech.kayys.numou.history.source.domain.*;
import tech.kayys.numou.history.source.spi.*;
import java.time.Instant;
import java.util.*;

/** Tenant-authorized relationship and contradiction editorial use cases. */
public final class HistoricalClaimRelationshipService {
    private final HistoricalSourceRepository sources;
    private final HistoricalClaimRelationshipRepository relationships;
    private final HistoricalSourceTenantContext tenantContext;
    private final HistoricalClaimLifecycleAuthorizationPort authorization;

    public HistoricalClaimRelationshipService(HistoricalSourceRepository sources,
            HistoricalClaimRelationshipRepository relationships, HistoricalSourceTenantContext tenantContext,
            HistoricalClaimLifecycleAuthorizationPort authorization) {
        this.sources=Objects.requireNonNull(sources); this.relationships=Objects.requireNonNull(relationships);
        this.tenantContext=Objects.requireNonNull(tenantContext); this.authorization=Objects.requireNonNull(authorization);
    }

    public HistoricalClaimRelation relate(HistoricalClaimRelation relation) {
        Objects.requireNonNull(relation);
        UUID tenant=requireTenant();
        authorization.requireCanReviseClaim(tenant,relation.fromClaimId(),relation.actorRef());
        authorization.requireCanReadClaim(tenant,relation.toClaimId());
        if(sources.findClaim(tenant,relation.fromClaimId()).isEmpty()
                || sources.findClaim(tenant,relation.toClaimId()).isEmpty())
            throw new IllegalArgumentException("Both related claims must exist in this tenant");
        // Exact revision existence is enforced by same-tenant composite foreign keys in PostgreSQL.
        // Historical revisions remain linkable after newer revisions are published.
        if(!relationships.appendRelation(tenant,relation))
            throw new HistoricalSourceConflictException("Relationship already exists or a referenced claim revision is unavailable");
        return relation;
    }

    public ClaimContradictionResolution resolve(UUID relationId, ClaimContradictionDecision decision,
            String rationale, String actorRef) {
        UUID tenant=requireTenant();
        HistoricalClaimRelation relation=relationships.findRelation(tenant,Objects.requireNonNull(relationId))
                .orElseThrow(()->new IllegalArgumentException("Claim relationship not found"));
        if(relation.type()!=HistoricalClaimRelationType.CONTRADICTS)
            throw new IllegalArgumentException("Only CONTRADICTS relationships can be editorially resolved");
        authorization.requireCanReviewClaim(tenant,relation.fromClaimId(),actorRef);
        authorization.requireCanReviewClaim(tenant,relation.toClaimId(),actorRef);
        List<ClaimContradictionResolution> history=relationships.listResolutions(tenant,relationId,200);
        long next=history.isEmpty()?1:Math.addExact(history.get(history.size()-1).sequence(),1);
        ClaimContradictionResolution resolution=new ClaimContradictionResolution(
                relationId,next,decision,rationale,actorRef,Instant.now());
        if(!relationships.appendResolution(tenant,resolution))
            throw new HistoricalSourceConflictException("Contradiction resolution sequence changed; reload and retry");
        List<ClaimContradictionResolution> persisted=relationships.listResolutions(tenant,relationId,200);
        return persisted.get(persisted.size()-1);
    }

    public List<HistoricalClaimRelation> list(HistoricalClaimId claimId,int limit) {
        UUID tenant=requireTenant(); authorization.requireCanReadClaim(tenant,claimId);
        return relationships.listRelations(tenant,claimId,limit);
    }

    public List<ClaimContradictionResolution> resolutionHistory(UUID relationId,int limit) {
        UUID tenant=requireTenant();
        HistoricalClaimRelation relation=relationships.findRelation(tenant,relationId)
                .orElseThrow(()->new IllegalArgumentException("Claim relationship not found"));
        authorization.requireCanReadClaim(tenant,relation.fromClaimId());
        authorization.requireCanReadClaim(tenant,relation.toClaimId());
        return relationships.listResolutions(tenant,relationId,limit);
    }

    private UUID requireTenant() {
        UUID tenant=tenantContext.requireTenantId();
        if(tenant==null) throw new IllegalStateException("Trusted tenant context is required");
        return tenant;
    }
}
