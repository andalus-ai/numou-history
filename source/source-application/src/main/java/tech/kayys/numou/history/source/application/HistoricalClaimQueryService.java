package tech.kayys.numou.history.source.application;

import tech.kayys.numou.history.source.domain.HistoricalClaimId;
import tech.kayys.numou.history.source.spi.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Authorization-aware historical claim discovery with revision-pinned evidence provenance. */
public final class HistoricalClaimQueryService {
    private static final int MAX_EVIDENCE_PER_CLAIM = 100;
    private final HistoricalClaimQueryRepository repository;
    private final HistoricalClaimProvenanceRepository provenanceRepository;
    private final HistoricalSourceTenantContext tenantContext;
    private final HistoricalClaimQueryAuthorizationPort authorization;

    public HistoricalClaimQueryService(HistoricalClaimQueryRepository repository,
            HistoricalClaimProvenanceRepository provenanceRepository,
            HistoricalSourceTenantContext tenantContext,
            HistoricalClaimQueryAuthorizationPort authorization) {
        this.repository = Objects.requireNonNull(repository);
        this.provenanceRepository = Objects.requireNonNull(provenanceRepository);
        this.tenantContext = Objects.requireNonNull(tenantContext);
        this.authorization = Objects.requireNonNull(authorization);
    }

    public HistoricalClaimQueryPage search(HistoricalClaimQuery query) {
        Objects.requireNonNull(query, "query");
        UUID tenant = Objects.requireNonNull(tenantContext.requireTenantId(), "trusted tenant context");
        authorization.requireCanSearchClaims(tenant);
        List<HistoricalClaimQueryHit> fetched = List.copyOf(repository.search(tenant, query));
        if (fetched.size() > query.limit() + 1)
            throw new IllegalStateException("query repository exceeded the bounded page contract");
        boolean hasMore = fetched.size() > query.limit();
        List<HistoricalClaimQueryHit> visible = fetched.subList(0, Math.min(query.limit(), fetched.size()));
        List<HistoricalClaimQueryHit> hydrated = new ArrayList<>(visible.size());
        for (HistoricalClaimQueryHit hit : visible) {
            HistoricalClaimId claimId = hit.claim().id();
            authorization.requireCanReadClaim(tenant, claimId);
            List<HistoricalClaimEvidenceProvenance> evidence = List.copyOf(
                    provenanceRepository.findEvidenceProvenance(
                            tenant, claimId, hit.revision().revision(), MAX_EVIDENCE_PER_CLAIM + 1));
            if (evidence.size() > MAX_EVIDENCE_PER_CLAIM)
                throw new IllegalStateException("claim provenance exceeds the bounded evidence contract");
            evidence.forEach(item -> authorization.requireCanReadSource(tenant, item.evidence().sourceId()));
            hydrated.add(new HistoricalClaimQueryHit(hit.claim(), hit.revision(), evidence));
        }
        HistoricalClaimQuery.Cursor next = hasMore && !visible.isEmpty()
                ? new HistoricalClaimQuery.Cursor(visible.get(visible.size() - 1).revision().recordedAt(),
                        visible.get(visible.size() - 1).claim().id().value())
                : null;
        return new HistoricalClaimQueryPage(hydrated, next);
    }
}
