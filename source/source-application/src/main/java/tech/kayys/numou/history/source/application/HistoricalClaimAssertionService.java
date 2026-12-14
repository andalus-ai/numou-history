package tech.kayys.numou.history.source.application;

import tech.kayys.numou.history.source.domain.HistoricalClaimAssertion;
import tech.kayys.numou.history.source.domain.HistoricalClaimId;
import tech.kayys.numou.history.source.domain.HistoricalClaimRevision;
import tech.kayys.numou.history.source.spi.HistoricalClaimLifecycleRepository;
import tech.kayys.numou.history.source.spi.HistoricalSourceRepository;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Tenant-authorized, revision-bound structured claim assertion use cases. */
public final class HistoricalClaimAssertionService {
    private final HistoricalSourceRepository sourceRepository;
    private final HistoricalClaimLifecycleRepository lifecycleRepository;
    private final HistoricalSourceTenantContext tenantContext;
    private final HistoricalClaimLifecycleAuthorizationPort authorization;

    public HistoricalClaimAssertionService(HistoricalSourceRepository sourceRepository,
            HistoricalClaimLifecycleRepository lifecycleRepository,
            HistoricalSourceTenantContext tenantContext,
            HistoricalClaimLifecycleAuthorizationPort authorization) {
        this.sourceRepository = Objects.requireNonNull(sourceRepository);
        this.lifecycleRepository = Objects.requireNonNull(lifecycleRepository);
        this.tenantContext = Objects.requireNonNull(tenantContext);
        this.authorization = Objects.requireNonNull(authorization);
    }

    public HistoricalClaimAssertion attach(HistoricalClaimAssertion assertion, String actorRef) {
        Objects.requireNonNull(assertion, "assertion");
        UUID tenant = requireTenant();
        authorization.requireCanReviseClaim(tenant, assertion.claimId(), actorRef);

        var claim = sourceRepository.findClaim(tenant, assertion.claimId())
                .orElseThrow(() -> new IllegalArgumentException("Historical claim not found"));
        if (!claim.subjectKind().equals(assertion.subjectKind())
                || !claim.subjectId().equals(assertion.subjectId())) {
            throw new IllegalArgumentException("Assertion subject must match the immutable claim subject");
        }

        HistoricalClaimRevision current = lifecycleRepository.findLatestClaimRevision(tenant, assertion.claimId())
                .orElseThrow(() -> new IllegalArgumentException("Historical claim lifecycle not found"));
        if (current.revision() != assertion.claimRevision()) {
            throw new HistoricalSourceConflictException("Assertion must target the current claim revision");
        }
        if (!lifecycleRepository.appendClaimAssertion(tenant, assertion)) {
            throw new HistoricalSourceConflictException("Claim revision changed or already has a structured assertion");
        }
        return assertion;
    }

    public Optional<HistoricalClaimAssertion> find(HistoricalClaimId claimId, long claimRevision) {
        UUID tenant = requireTenant();
        Objects.requireNonNull(claimId, "claimId");
        if (claimRevision < 1) throw new IllegalArgumentException("claimRevision must be positive");
        authorization.requireCanReadClaim(tenant, claimId);
        return lifecycleRepository.findClaimAssertion(tenant, claimId, claimRevision);
    }

    private UUID requireTenant() {
        UUID tenant = tenantContext.requireTenantId();
        if (tenant == null) throw new IllegalStateException("Trusted tenant context is required");
        return tenant;
    }
}
