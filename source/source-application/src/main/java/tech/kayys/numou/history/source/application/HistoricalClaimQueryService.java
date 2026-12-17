package tech.kayys.numou.history.source.application;

import tech.kayys.numou.history.source.domain.HistoricalClaimId;
import tech.kayys.numou.history.source.spi.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Authorization-aware historical claim discovery over one consistent persistence snapshot. */
public final class HistoricalClaimQueryService {
    private static final int MAX_EVIDENCE_PER_CLAIM = 100;
    private final HistoricalClaimQueryReadUnitOfWork readUnitOfWork;
    private final HistoricalSourceTenantContext tenantContext;
    private final HistoricalClaimQueryAuthorizationPort authorization;

    public HistoricalClaimQueryService(HistoricalClaimQueryReadUnitOfWork readUnitOfWork,
            HistoricalSourceTenantContext tenantContext,
            HistoricalClaimQueryAuthorizationPort authorization) {
        this.readUnitOfWork = Objects.requireNonNull(readUnitOfWork);
        this.tenantContext = Objects.requireNonNull(tenantContext);
        this.authorization = Objects.requireNonNull(authorization);
    }

    /**
     * Transport boundary for clients: accepts and returns only authenticated opaque tokens.
     * The tenant is resolved from trusted host context, never from the token or query DTO.
     */
    public HistoricalClaimQueryTokenPage searchWithToken(
            HistoricalClaimQuery query, String continuationToken, HistoricalClaimQueryCursorCodec codec) {
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(codec, "codec");
        if (query.after() != null)
            throw new IllegalArgumentException("transport queries must not supply a typed cursor");
        UUID tenant = Objects.requireNonNull(tenantContext.requireTenantId(), "trusted tenant context");
        HistoricalClaimQuery.Cursor cursor = continuationToken == null
                ? null : codec.decode(tenant, query, continuationToken);
        HistoricalClaimQuery effective = new HistoricalClaimQuery(
                query.text(), query.subjectKind(), query.subjectId(), query.predicateCode(),
                query.status(), query.recordedAtOrBefore(), query.validAt(), cursor, query.limit());
        HistoricalClaimQueryPage page = search(tenant, effective);
        String nextToken = page.nextCursor() == null ? null : codec.encode(tenant, query, page.nextCursor());
        return new HistoricalClaimQueryTokenPage(page.items(), nextToken);
    }

    public HistoricalClaimQueryPage search(HistoricalClaimQuery query) {
        Objects.requireNonNull(query, "query");
        UUID tenant = Objects.requireNonNull(tenantContext.requireTenantId(), "trusted tenant context");
        return search(tenant, query);
    }

    private HistoricalClaimQueryPage search(UUID tenant, HistoricalClaimQuery query) {
        authorization.requireCanSearchClaims(tenant);
        return readUnitOfWork.execute(tenant, session -> {
            long snapshotSequence = query.after() == null
                    ? session.highWaterMark()
                    : query.after().snapshotSequence();
            List<HistoricalClaimQueryHit> fetched = List.copyOf(session.search(query, snapshotSequence));
            if (fetched.size() > query.limit() + 1)
                throw new IllegalStateException("query repository exceeded the bounded page contract");
            boolean hasMore = fetched.size() > query.limit();
            List<HistoricalClaimQueryHit> visible = fetched.subList(0, Math.min(query.limit(), fetched.size()));
            Set<HistoricalClaimId> visibleClaimIds = new HashSet<>();
            for (HistoricalClaimQueryHit hit : visible) {
                HistoricalClaimId claimId = hit.claim().id();
                visibleClaimIds.add(claimId);
                authorization.requireCanReadClaim(tenant, claimId);
            }
            Map<HistoricalClaimId, List<HistoricalClaimEvidenceProvenance>> evidenceByClaim =
                    session.findEvidenceProvenance(visible, MAX_EVIDENCE_PER_CLAIM + 1);
            if (!visibleClaimIds.containsAll(evidenceByClaim.keySet()))
                throw new IllegalStateException("provenance repository returned an unselected claim");
            List<HistoricalClaimQueryHit> hydrated = new ArrayList<>(visible.size());
            for (HistoricalClaimQueryHit hit : visible) {
                HistoricalClaimId claimId = hit.claim().id();
                List<HistoricalClaimEvidenceProvenance> evidence = List.copyOf(
                        evidenceByClaim.getOrDefault(claimId, List.of()));
                if (evidence.size() > MAX_EVIDENCE_PER_CLAIM)
                    throw new IllegalStateException("claim provenance exceeds the bounded evidence contract");
                for (HistoricalClaimEvidenceProvenance item : evidence) {
                    if (!item.evidence().claimId().equals(claimId))
                        throw new IllegalStateException("provenance repository returned evidence for another claim");
                    authorization.requireCanReadSource(tenant, item.evidence().sourceId());
                }
                hydrated.add(new HistoricalClaimQueryHit(hit.claim(), hit.revision(), evidence));
            }
            HistoricalClaimQuery.Cursor next = hasMore && !visible.isEmpty()
                    ? new HistoricalClaimQuery.Cursor(visible.get(visible.size() - 1).revision().recordedAt(),
                            visible.get(visible.size() - 1).claim().id().value(), snapshotSequence)
                    : null;
            return new HistoricalClaimQueryPage(hydrated, next);
        });
    }
}
