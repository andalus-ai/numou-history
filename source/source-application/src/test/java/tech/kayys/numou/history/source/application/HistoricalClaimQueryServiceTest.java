package tech.kayys.numou.history.source.application;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.history.source.domain.*;
import tech.kayys.numou.history.source.spi.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;

class HistoricalClaimQueryServiceTest {
    @Test void searchUsesTrustedTenantAndAuthorizesClaimAndSourcesInsideSnapshot() {
        UUID tenant = UUID.randomUUID();
        HistoricalClaimQueryHit hit = hit(UUID.randomUUID(), Instant.parse("2026-01-01T00:00:00Z"));
        AtomicInteger searchAuthorizations = new AtomicInteger();
        AtomicInteger claimAuthorizations = new AtomicInteger();
        AtomicInteger snapshotExecutions = new AtomicInteger();
        HistoricalClaimQueryAuthorizationPort authorization = new HistoricalClaimQueryAuthorizationPort() {
            public void requireCanSearchClaims(UUID tenantId) {
                assertEquals(tenant, tenantId); searchAuthorizations.incrementAndGet();
            }
            public void requireCanReadClaim(UUID tenantId, HistoricalClaimId claimId) {
                assertEquals(tenant, tenantId); assertEquals(hit.claim().id(), claimId);
                claimAuthorizations.incrementAndGet();
            }
            public void requireCanReadSource(UUID tenantId, HistoricalSourceId sourceId) {}
        };
        HistoricalClaimQueryReadUnitOfWork uow = unitOfWork(session -> {
            snapshotExecutions.incrementAndGet();
            return List.of(hit);
        });
        HistoricalClaimQueryService service = new HistoricalClaimQueryService(uow, () -> tenant, authorization);

        HistoricalClaimQueryPage page = service.search(query(10));

        assertEquals(List.of(hit), page.items());
        assertNull(page.nextCursor());
        assertEquals(1, searchAuthorizations.get());
        assertEquals(1, claimAuthorizations.get());
        assertEquals(1, snapshotExecutions.get());
    }

    @Test void provenanceIsHydratedAndSourceVisibilityIsAuthorizedWithinSameSnapshot() {
        UUID tenant = UUID.randomUUID();
        HistoricalClaimQueryHit hit = hit(UUID.randomUUID(), Instant.parse("2026-01-01T00:00:00Z"));
        HistoricalSourceId sourceId = new HistoricalSourceId(UUID.randomUUID());
        Instant sourceTime = Instant.parse("1900-01-01T00:00:00Z");
        HistoricalSource source = HistoricalSource.register(sourceId, HistoricalSourceKind.BOOK,
                "Archive volume", null, null, "https://example.org/archive", "Publisher",
                "1900", "en", sourceTime);
        ClaimEvidence evidence = ClaimEvidence.create(hit.claim().id(), sourceId, 1,
                EvidenceRelation.SUPPORTS, EvidenceLocatorType.PAGE, "12", "Relevant passage", sourceTime);
        HistoricalClaimEvidenceProvenance provenance = new HistoricalClaimEvidenceProvenance(evidence, source, null);
        AtomicInteger sourceReads = new AtomicInteger();
        HistoricalClaimQueryReadUnitOfWork uow = unitOfWork(session -> {
            assertEquals(List.of(hit), session.search(query(10)));
            return session.findEvidenceProvenance(hit.claim().id(), hit.revision().revision(), 101);
        }, List.of(hit), List.of(provenance));
        HistoricalClaimQueryService service = new HistoricalClaimQueryService(uow, () -> tenant,
                new HistoricalClaimQueryAuthorizationPort() {
                    public void requireCanSearchClaims(UUID tenantId) {}
                    public void requireCanReadClaim(UUID tenantId, HistoricalClaimId claimId) {}
                    public void requireCanReadSource(UUID tenantId, HistoricalSourceId actual) {
                        assertEquals(sourceId, actual); sourceReads.incrementAndGet();
                    }
                });

        HistoricalClaimQueryHit result = service.search(query(10)).items().get(0);

        assertEquals(List.of(provenance), result.provenance());
        assertEquals(source, result.provenance().get(0).sourceRevision());
        assertEquals(1, sourceReads.get());
    }

    @Test void unauthorizedSourceAbortsTheWholeSnapshotResult() {
        UUID tenant = UUID.randomUUID();
        HistoricalClaimQueryHit hit = hit(UUID.randomUUID(), Instant.parse("2026-01-01T00:00:00Z"));
        HistoricalSourceId sourceId = new HistoricalSourceId(UUID.randomUUID());
        Instant now = Instant.parse("1900-01-01T00:00:00Z");
        HistoricalSource source = HistoricalSource.register(sourceId, HistoricalSourceKind.BOOK,
                "Archive", null, null, "https://example.org", "Publisher", "1900", "en", now);
        ClaimEvidence evidence = ClaimEvidence.create(hit.claim().id(), sourceId, 1,
                EvidenceRelation.SUPPORTS, EvidenceLocatorType.PAGE, "1", "Excerpt", now);
        HistoricalClaimEvidenceProvenance provenance = new HistoricalClaimEvidenceProvenance(evidence, source, null);
        HistoricalClaimQueryService service = new HistoricalClaimQueryService(
                unitOfWork(session -> List.of(hit), List.of(hit), List.of(provenance)), () -> tenant,
                new HistoricalClaimQueryAuthorizationPort() {
                    public void requireCanSearchClaims(UUID tenantId) {}
                    public void requireCanReadClaim(UUID tenantId, HistoricalClaimId claimId) {}
                    public void requireCanReadSource(UUID tenantId, HistoricalSourceId id) {
                        throw new SecurityException("source access denied");
                    }
                });

        assertThrows(SecurityException.class, () -> service.search(query(10)));
    }

    @Test void queryRejectsUnboundedPageSizesAndInvalidPredicateCodes() {
        assertThrows(IllegalArgumentException.class,
                () -> new HistoricalClaimQuery(null, null, null, null, null, null, null, null, 101));
        assertThrows(IllegalArgumentException.class,
                () -> new HistoricalClaimQuery(null, null, null, "contains spaces", null, null, null, null, 10));
    }

    @Test void pageReturnsStableCursorWhenRepositoryHasMoreRows() {
        UUID tenant = UUID.randomUUID();
        Instant time = Instant.parse("2026-01-01T00:00:00Z");
        HistoricalClaimQueryHit first = hit(UUID.randomUUID(), time);
        HistoricalClaimQueryHit second = hit(UUID.randomUUID(), time.minusSeconds(1));
        HistoricalClaimQueryService service = new HistoricalClaimQueryService(
                unitOfWork(session -> List.of(first, second), List.of(first, second), List.of()),
                () -> tenant, allowAll());

        HistoricalClaimQueryPage page = service.search(query(1));

        assertEquals(List.of(first), page.items());
        assertEquals(new HistoricalClaimQuery.Cursor(time, first.claim().id().value()), page.nextCursor());
    }

    private static HistoricalClaimQueryAuthorizationPort allowAll() {
        return new HistoricalClaimQueryAuthorizationPort() {
            public void requireCanSearchClaims(UUID tenantId) {}
            public void requireCanReadClaim(UUID tenantId, HistoricalClaimId claimId) {}
            public void requireCanReadSource(UUID tenantId, HistoricalSourceId sourceId) {}
        };
    }

    private static <T> HistoricalClaimQueryReadUnitOfWork unitOfWork(Function<HistoricalClaimQueryReadUnitOfWork.Session, T> work) {
        return unitOfWork(work, List.of(), List.of());
    }

    private static <T> HistoricalClaimQueryReadUnitOfWork unitOfWork(
            Function<HistoricalClaimQueryReadUnitOfWork.Session, T> work,
            List<HistoricalClaimQueryHit> hits,
            List<HistoricalClaimEvidenceProvenance> provenance) {
        return new HistoricalClaimQueryReadUnitOfWork() {
            @Override public <R> R execute(UUID tenantId, Function<Session, R> callback) {
                return callback.apply(new Session() {
                    @Override public List<HistoricalClaimQueryHit> search(HistoricalClaimQuery query) {
                        return hits.isEmpty() ? castHits(work.apply(this)) : hits;
                    }
                    @Override public List<HistoricalClaimEvidenceProvenance> findEvidenceProvenance(
                            HistoricalClaimId claimId, long revision, int limit) {
                        return provenance;
                    }
                });
            }
            @SuppressWarnings("unchecked")
            private List<HistoricalClaimQueryHit> castHits(T value) {
                return (List<HistoricalClaimQueryHit>) value;
            }
        };
    }

    private static HistoricalClaimQuery query(int limit) {
        return new HistoricalClaimQuery(null, null, null, null, null, null, null, null, limit);
    }

    private static HistoricalClaimQueryHit hit(UUID id, Instant time) {
        HistoricalClaimId claimId = new HistoricalClaimId(id);
        HistoricalClaim claim = new HistoricalClaim(claimId, "PERSON", "p-" + id, "statement", time, 1);
        HistoricalClaimRevision revision = new HistoricalClaimRevision(claimId, 1, "statement",
                HistoricalClaimStatus.DRAFT, "created", "actor", time, null);
        return new HistoricalClaimQueryHit(claim, revision);
    }
}
