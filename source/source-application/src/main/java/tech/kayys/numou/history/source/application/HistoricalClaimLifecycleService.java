package tech.kayys.numou.history.source.application;

import tech.kayys.numou.history.source.domain.*;
import tech.kayys.numou.history.source.spi.HistoricalClaimLifecycleRepository;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Tenant-authorized claim revision and editorial lifecycle use cases. */
public final class HistoricalClaimLifecycleService {
    private final HistoricalClaimLifecycleRepository repository;
    private final HistoricalSourceTenantContext tenantContext;
    private final HistoricalClaimLifecycleAuthorizationPort authorization;
    private final Clock clock;

    public HistoricalClaimLifecycleService(HistoricalClaimLifecycleRepository repository,
            HistoricalSourceTenantContext tenantContext,
            HistoricalClaimLifecycleAuthorizationPort authorization, Clock clock) {
        this.repository = Objects.requireNonNull(repository);
        this.tenantContext = Objects.requireNonNull(tenantContext);
        this.authorization = Objects.requireNonNull(authorization);
        this.clock = Objects.requireNonNull(clock);
    }

    public Optional<HistoricalClaimRevision> findCurrent(HistoricalClaimId claimId) {
        UUID tenant = requireTenant();
        Objects.requireNonNull(claimId);
        authorization.requireCanReadClaim(tenant, claimId);
        return repository.findLatestClaimRevision(tenant, claimId);
    }

    /** Reads the claim revision visible at a record-time instant, not valid-time. */
    public Optional<HistoricalClaimRevision> findAsOf(HistoricalClaimId claimId, java.time.Instant recordedAt) {
        UUID tenant = requireTenant();
        Objects.requireNonNull(claimId, "claimId");
        Objects.requireNonNull(recordedAt, "recordedAt");
        authorization.requireCanReadClaim(tenant, claimId);
        return repository.findClaimRevisionAsOf(tenant, claimId, recordedAt);
    }

    public List<HistoricalClaimRevision> history(HistoricalClaimId claimId, int limit) {
        UUID tenant = requireTenant();
        Objects.requireNonNull(claimId);
        validateLimit(limit);
        authorization.requireCanReadClaim(tenant, claimId);
        return List.copyOf(repository.listClaimRevisions(tenant, claimId, limit));
    }

    public HistoricalClaimRevision revise(HistoricalClaimId claimId, long expectedRevision,
            String statement, String reason, String actorRef) {
        UUID tenant = requireTenant();
        Objects.requireNonNull(claimId);
        authorization.requireCanReviseClaim(tenant, claimId, actorRef);
        HistoricalClaimRevision current = current(tenant, claimId);
        requireExpected(current, expectedRevision);
        if (current.status() != HistoricalClaimStatus.DRAFT && current.status() != HistoricalClaimStatus.REJECTED)
            throw new IllegalStateException("only draft or rejected claims can be edited");
        HistoricalClaimRevision next = current.next(statement, current.status(), reason, actorRef,
                clock.instant(), null);
        if (!repository.appendClaimRevision(tenant, next, expectedRevision))
            throw new HistoricalSourceConflictException("Claim revision changed concurrently");
        return next;
    }

    public HistoricalClaimRevision submit(HistoricalClaimId claimId, long expectedRevision,
            String reason, String actorRef) {
        return transition(claimId, expectedRevision, HistoricalClaimStatus.IN_REVIEW, reason, actorRef, null, false);
    }

    public HistoricalClaimRevision decide(HistoricalClaimId claimId, long expectedRevision,
            boolean accepted, String reason, String reviewerRef) {
        return transition(claimId, expectedRevision,
                accepted ? HistoricalClaimStatus.ACCEPTED : HistoricalClaimStatus.REJECTED,
                reason, reviewerRef, null, true);
    }

    public HistoricalClaimRevision supersede(HistoricalClaimId claimId, long expectedRevision,
            HistoricalClaimId replacementId, String reason, String actorRef) {
        Objects.requireNonNull(replacementId, "replacementId");
        if (claimId.equals(replacementId)) throw new IllegalArgumentException("replacement claim must be different");
        return transition(claimId, expectedRevision, HistoricalClaimStatus.SUPERSEDED,
                reason, actorRef, replacementId, false);
    }

    private HistoricalClaimRevision transition(HistoricalClaimId claimId, long expectedRevision,
            HistoricalClaimStatus status, String reason, String actorRef,
            HistoricalClaimId replacement, boolean review) {
        UUID tenant = requireTenant();
        Objects.requireNonNull(claimId);
        if (review) authorization.requireCanReviewClaim(tenant, claimId, actorRef);
        else if (replacement != null) authorization.requireCanSupersedeClaim(tenant, claimId, replacement, actorRef);
        else authorization.requireCanReviseClaim(tenant, claimId, actorRef);
        HistoricalClaimRevision current = current(tenant, claimId);
        requireExpected(current, expectedRevision);
        if (status == HistoricalClaimStatus.ACCEPTED
                && !repository.hasAcceptedSupportingEvidence(tenant, claimId, expectedRevision))
            throw new IllegalStateException("claim acceptance requires at least one supporting evidence item accepted for the current claim revision");
        HistoricalClaimRevision next = current.next(current.statement(), status, reason, actorRef,
                clock.instant(), replacement);
        if (!repository.appendClaimRevision(tenant, next, expectedRevision))
            throw new HistoricalSourceConflictException("Claim lifecycle changed concurrently");
        return next;
    }

    private HistoricalClaimRevision current(UUID tenant, HistoricalClaimId id) {
        return repository.findLatestClaimRevision(tenant, id)
                .orElseThrow(() -> new IllegalArgumentException("Historical claim not found"));
    }

    private static void requireExpected(HistoricalClaimRevision current, long expected) {
        if (current.revision() != expected)
            throw new HistoricalSourceConflictException("Claim revision changed; reload before retrying");
    }

    private UUID requireTenant() {
        UUID tenant = tenantContext.requireTenantId();
        if (tenant == null) throw new IllegalStateException("Trusted tenant context is required");
        return tenant;
    }

    private static void validateLimit(int limit) {
        if (limit < 1 || limit > 200) throw new IllegalArgumentException("limit must be between 1 and 200");
    }
}
