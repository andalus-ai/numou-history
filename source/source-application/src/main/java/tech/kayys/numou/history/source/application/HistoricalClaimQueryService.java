package tech.kayys.numou.history.source.application;

import tech.kayys.numou.history.source.domain.HistoricalClaimId;
import tech.kayys.numou.history.source.spi.HistoricalClaimQuery;
import tech.kayys.numou.history.source.spi.HistoricalClaimQueryHit;
import tech.kayys.numou.history.source.spi.HistoricalClaimQueryRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Authorization-aware historical claim discovery over the authoritative read store. */
public final class HistoricalClaimQueryService {
    private final HistoricalClaimQueryRepository repository;
    private final HistoricalSourceTenantContext tenantContext;
    private final HistoricalClaimQueryAuthorizationPort authorization;

    public HistoricalClaimQueryService(HistoricalClaimQueryRepository repository,
            HistoricalSourceTenantContext tenantContext,
            HistoricalClaimQueryAuthorizationPort authorization) {
        this.repository = Objects.requireNonNull(repository);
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
        for (HistoricalClaimQueryHit hit : visible)
            authorization.requireCanReadClaim(tenant, new HistoricalClaimId(hit.claim().id().value()));
        HistoricalClaimQuery.Cursor next = hasMore && !visible.isEmpty()
                ? new HistoricalClaimQuery.Cursor(visible.get(visible.size() - 1).revision().recordedAt(),
                        visible.get(visible.size() - 1).claim().id().value())
                : null;
        return new HistoricalClaimQueryPage(visible, next);
    }
}
