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
    @Test void searchUsesTrustedTenantAndAuthorizesClaimInsideSnapshot() {
        UUID tenant = UUID.randomUUID();
        HistoricalClaimQueryHit hit = hit(UUID.randomUUID(), Instant.parse("2026-01-01T00:00:00Z"));
        AtomicInteger searchAuth = new AtomicInteger();
        AtomicInteger claimAuth = new AtomicInteger();
        AtomicInteger transactions = new AtomicInteger();
        HistoricalClaimQueryReadUnitOfWork uow = unitOfWork(List.of(hit), List.of(), transactions);
        HistoricalClaimQueryService service = new HistoricalClaimQueryService(uow, () -> tenant,
                new HistoricalClaimQueryAuthorizationPort() {
                    public void requireCanSearchClaims(UUID id) { assertEquals(tenant, id); searchAuth.incrementAndGet(); }
                    public void requireCanReadClaim(UUID id, HistoricalClaimId claimId) {
                        assertEquals(tenant, id); assertEquals(hit.claim().id(), claimId); claimAuth.incrementAndGet();
                    }
                    public void requireCanReadSource(UUID id, HistoricalSourceId sourceId) {}
                });

        HistoricalClaimQueryPage page = service.search(query(10));

        assertEquals(List.of(hit), page.items());
        assertNull(page.nextCursor());
        assertEquals(1, searchAuth.get());
        assertEquals(1, claimAuth.get());
        assertEquals(1, transactions.get());
    }

    @Test void provenanceIsHydratedAndSourceVisibilityIsAuthorized() {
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
        HistoricalClaimQueryService service = new HistoricalClaimQueryService(
                unitOfWork(List.of(hit), List.of(provenance), new AtomicInteger()), () -> tenant,
                new HistoricalClaimQueryAuthorizationPort() {
                    public void requireCanSearchClaims(UUID id) {}
                    public void requireCanReadClaim(UUID id, HistoricalClaimId claimId) {}
                    public void requireCanReadSource(UUID id, HistoricalSourceId actual) {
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
                unitOfWork(List.of(hit), List.of(provenance), new AtomicInteger()), () -> tenant,
                new HistoricalClaimQueryAuthorizationPort() {
                    public void requireCanSearchClaims(UUID id) {}
                    public void requireCanReadClaim(UUID id, HistoricalClaimId claimId) {}
                    public void requireCanReadSource(UUID id, HistoricalSourceId id2) {
                        throw new SecurityException("source access denied");
                    }
                });

        assertThrows(SecurityException.class, () -> service.search(query(10)));
    }

    @Test void pageHydratesAllClaimsWithOneBatchCall() {
        UUID tenant = UUID.randomUUID();
        Instant time = Instant.parse("2026-01-01T00:00:00Z");
        HistoricalClaimQueryHit first = hit(UUID.randomUUID(), time);
        HistoricalClaimQueryHit second = hit(UUID.randomUUID(), time.minusSeconds(1));
        AtomicInteger batchCalls = new AtomicInteger();
        HistoricalClaimQueryReadUnitOfWork uow = new HistoricalClaimQueryReadUnitOfWork() {
            @Override public <T> T execute(UUID tenantId, Function<Session, T> callback) {
                return callback.apply(new Session() {
                    @Override public long highWaterMark() { return 900; }
                    @Override public List<HistoricalClaimQueryHit> search(HistoricalClaimQuery q, long watermark) {
                        return List.of(first, second);
                    }
                    @Override public java.util.Map<HistoricalClaimId, List<HistoricalClaimEvidenceProvenance>>
                            findEvidenceProvenance(List<HistoricalClaimQueryHit> selected, int limit) {
                        batchCalls.incrementAndGet();
                        assertEquals(List.of(first, second), selected);
                        assertEquals(101, limit);
                        return java.util.Map.of();
                    }
                });
            }
        };
        HistoricalClaimQueryService service = new HistoricalClaimQueryService(uow, () -> tenant, allowAll());

        HistoricalClaimQueryPage page = service.search(query(10));

        assertEquals(2, page.items().size());
        assertEquals(1, batchCalls.get());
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
                unitOfWork(List.of(first, second), List.of(), new AtomicInteger()), () -> tenant, allowAll());

        HistoricalClaimQueryPage page = service.search(query(1));

        assertEquals(List.of(first), page.items());
        assertEquals(new HistoricalClaimQuery.Cursor(time, first.claim().id().value(), 900), page.nextCursor());
    }


    @Test void tokenBoundaryRoundTripsContinuationWithoutExposingTypedCursor() {
        UUID tenant = UUID.randomUUID();
        Instant time = Instant.parse("2026-01-01T00:00:00Z");
        HistoricalClaimQueryHit first = hit(UUID.randomUUID(), time);
        HistoricalClaimQueryHit second = hit(UUID.randomUUID(), time.minusSeconds(1));
        HistoricalClaimQueryService service = new HistoricalClaimQueryService(
                unitOfWork(List.of(first, second), List.of(), new AtomicInteger()), () -> tenant, allowAll());
        byte[] secret = new byte[32];
        var keys = new HistoricalClaimQueryCursorKeyProvider() {
            public SigningKey currentKey() { return new SigningKey("test-key", secret); }
            public SigningKey findVerificationKey(String id) {
                return "test-key".equals(id) ? new SigningKey("test-key", secret) : null;
            }
        };
        var codec = new HistoricalClaimQueryCursorCodec(keys,
                java.time.Clock.fixed(time, java.time.ZoneOffset.UTC), java.time.Duration.ofHours(1));
        HistoricalClaimQuery query = query(1);

        HistoricalClaimQueryTokenPage firstPage = service.searchWithToken(query, null, codec);
        assertNotNull(firstPage.nextCursorToken());
        assertEquals(900, codec.decode(tenant, query, firstPage.nextCursorToken()).snapshotSequence());
        HistoricalClaimQueryTokenPage nextPage = service.searchWithToken(query, firstPage.nextCursorToken(), codec);
        assertNotNull(nextPage);
        assertThrows(IllegalArgumentException.class,
                () -> service.searchWithToken(query, firstPage.nextCursorToken() + "x", codec));
    }

    private static HistoricalClaimQueryReadUnitOfWork unitOfWork(
            List<HistoricalClaimQueryHit> hits, List<HistoricalClaimEvidenceProvenance> provenance,
            AtomicInteger executions) {
        return new HistoricalClaimQueryReadUnitOfWork() {
            @Override public <T> T execute(UUID tenantId, Function<Session, T> callback) {
                executions.incrementAndGet();
                return callback.apply(new Session() {
                    @Override public long highWaterMark() { return 900; }
                    @Override public List<HistoricalClaimQueryHit> search(HistoricalClaimQuery query, long snapshotSequence) {
                        assertEquals(900, snapshotSequence);
                        return hits;
                    }
                    @Override public java.util.Map<HistoricalClaimId, List<HistoricalClaimEvidenceProvenance>>
                            findEvidenceProvenance(List<HistoricalClaimQueryHit> selected, int limit) {
                        assertEquals(101, limit);
                        java.util.Map<HistoricalClaimId, List<HistoricalClaimEvidenceProvenance>> result =
                                new java.util.LinkedHashMap<>();
                        for (HistoricalClaimQueryHit hit : selected) {
                            List<HistoricalClaimEvidenceProvenance> matching = provenance.stream()
                                    .filter(item -> item.evidence().claimId().equals(hit.claim().id())).toList();
                            if (!matching.isEmpty()) result.put(hit.claim().id(), matching);
                        }
                        return java.util.Map.copyOf(result);
                    }
                });
            }
        };
    }

    private static HistoricalClaimQueryAuthorizationPort allowAll() {
        return new HistoricalClaimQueryAuthorizationPort() {
            public void requireCanSearchClaims(UUID id) {}
            public void requireCanReadClaim(UUID id, HistoricalClaimId claimId) {}
            public void requireCanReadSource(UUID id, HistoricalSourceId sourceId) {}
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
