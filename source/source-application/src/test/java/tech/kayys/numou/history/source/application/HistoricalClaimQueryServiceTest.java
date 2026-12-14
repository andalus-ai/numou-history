package tech.kayys.numou.history.source.application;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.history.source.domain.*;
import tech.kayys.numou.history.source.spi.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class HistoricalClaimQueryServiceTest {
    @Test void searchUsesTrustedTenantAndAuthorizesEveryReturnedClaim() {
        UUID tenant = UUID.randomUUID();
        UUID claimUuid = UUID.randomUUID();
        HistoricalClaimId id = new HistoricalClaimId(claimUuid);
        Instant recordedAt = Instant.parse("2026-01-01T00:00:00Z");
        HistoricalClaim claim = new HistoricalClaim(id, "PERSON", "person-1", "A historical statement",
                recordedAt, 2);
        HistoricalClaimRevision revision = new HistoricalClaimRevision(id, 2, "A historical statement",
                HistoricalClaimStatus.ACCEPTED, "reviewed", "editor-1", recordedAt, null);
        HistoricalClaimQueryHit hit = new HistoricalClaimQueryHit(claim, revision);
        AtomicInteger searchAuthorizations = new AtomicInteger();
        AtomicInteger readAuthorizations = new AtomicInteger();
        HistoricalClaimQueryRepository repository = (tenantId, query) -> {
            assertEquals(tenant, tenantId);
            return List.of(hit);
        };
        HistoricalClaimQueryAuthorizationPort authorization = new HistoricalClaimQueryAuthorizationPort() {
            public void requireCanSearchClaims(UUID tenantId) { assertEquals(tenant, tenantId); searchAuthorizations.incrementAndGet(); }
            public void requireCanReadClaim(UUID tenantId, HistoricalClaimId claimId) {
                assertEquals(tenant, tenantId); assertEquals(id, claimId); readAuthorizations.incrementAndGet();
            }
        };
        HistoricalClaimQueryService service = new HistoricalClaimQueryService(repository, () -> tenant, authorization);

        HistoricalClaimQueryPage page = service.search(new HistoricalClaimQuery(null, null, null, null,
                null, null, null, null, 10));

        assertEquals(List.of(hit), page.items());
        assertNull(page.nextCursor());
        assertEquals(1, searchAuthorizations.get());
        assertEquals(1, readAuthorizations.get());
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
                (tenantId, query) -> List.of(first, second), () -> tenant,
                new HistoricalClaimQueryAuthorizationPort() {
                    public void requireCanSearchClaims(UUID tenantId) {}
                    public void requireCanReadClaim(UUID tenantId, HistoricalClaimId claimId) {}
                });

        HistoricalClaimQueryPage page = service.search(new HistoricalClaimQuery(null, null, null, null,
                null, null, null, null, 1));

        assertEquals(List.of(first), page.items());
        assertEquals(new HistoricalClaimQuery.Cursor(time, first.claim().id().value()), page.nextCursor());
    }

    private static HistoricalClaimQueryHit hit(UUID id, Instant time) {
        HistoricalClaimId claimId = new HistoricalClaimId(id);
        HistoricalClaim claim = new HistoricalClaim(claimId, "PERSON", "p-" + id, "statement", time, 1);
        HistoricalClaimRevision revision = new HistoricalClaimRevision(claimId, 1, "statement",
                HistoricalClaimStatus.DRAFT, "created", "actor", time, null);
        return new HistoricalClaimQueryHit(claim, revision);
    }
}
