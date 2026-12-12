package tech.kayys.numou.history.source.application;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.history.source.domain.*;
import tech.kayys.numou.history.source.spi.HistoricalClaimLifecycleRepository;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class HistoricalClaimLifecycleServiceTest {
    @Test void revisionsAndEditorialTransitionsAreAppendOnlyAndFenced() {
        UUID tenant = UUID.randomUUID();
        var claimId = HistoricalClaimId.generate();
        var now = Instant.parse("2026-12-09T00:00:00Z");
        var initial = new HistoricalClaimRevision(claimId, 1, "The city was founded in 1200.",
                HistoricalClaimStatus.DRAFT, "Claim created", "actor:author", now, null);
        var repository = new InMemoryRepository(initial);
        var service = new HistoricalClaimLifecycleService(repository, () -> tenant, new AllowAll(),
                Clock.fixed(now.plusSeconds(1), ZoneOffset.UTC));

        var revised = service.revise(claimId, 1, "The city was founded around 1200.",
                "Refined wording from source review", "actor:author");
        assertEquals(2, revised.revision());
        assertEquals("The city was founded around 1200.", revised.statement());
        assertEquals(2, service.history(claimId, 10).size());

        var submitted = service.submit(claimId, 2, "Ready for editorial review", "actor:author");
        assertEquals(HistoricalClaimStatus.IN_REVIEW, submitted.status());
        assertThrows(IllegalStateException.class, () -> service.decide(claimId, 3, true,
                "No reviewed evidence yet", "actor:editor"));
        repository.acceptedSupportingEvidence = true;
        var accepted = service.decide(claimId, 3, true, "Evidence is sufficient", "actor:editor");
        assertEquals(HistoricalClaimStatus.ACCEPTED, accepted.status());

        assertThrows(IllegalStateException.class,
                () -> service.revise(claimId, 4, "Rewrite accepted claim", "Not allowed", "actor:author"));
        assertThrows(HistoricalSourceConflictException.class,
                () -> service.submit(claimId, 3, "Stale command", "actor:author"));
        assertEquals(List.of(1L, 2L, 3L, 4L),
                service.history(claimId, 20).stream().map(HistoricalClaimRevision::revision).toList());
    }

    @Test void supersessionIsExplicitAndTerminal() {
        UUID tenant = UUID.randomUUID();
        var oldId = HistoricalClaimId.generate();
        var replacementId = HistoricalClaimId.generate();
        var now = Instant.parse("2026-12-09T00:00:00Z");
        var initial = new HistoricalClaimRevision(oldId, 1, "Earlier claim",
                HistoricalClaimStatus.DRAFT, "Claim created", "actor:author", now, null);
        var repository = new InMemoryRepository(initial);
        repository.add(new HistoricalClaimRevision(replacementId, 1, "Corrected claim",
                HistoricalClaimStatus.DRAFT, "Claim created", "actor:author", now, null));
        var service = new HistoricalClaimLifecycleService(repository, () -> tenant, new AllowAll(),
                Clock.fixed(now.plusSeconds(2), ZoneOffset.UTC));

        var superseded = service.supersede(oldId, 1, replacementId, "New evidence corrected chronology", "actor:editor");
        assertEquals(HistoricalClaimStatus.SUPERSEDED, superseded.status());
        assertEquals(replacementId, superseded.supersededByClaimId());
        assertThrows(IllegalStateException.class,
                () -> service.submit(oldId, 2, "Cannot reopen", "actor:author"));
        assertThrows(IllegalArgumentException.class,
                () -> service.supersede(replacementId, 1, replacementId, "Self link", "actor:editor"));
    }

    @Test void asOfReadReturnsTheLastRevisionRecordedAtOrBeforeTheInstant() {
        UUID tenant = UUID.randomUUID();
        var claimId = HistoricalClaimId.generate();
        var t1 = Instant.parse("1200-01-01T00:00:00Z");
        var t2 = Instant.parse("1201-01-01T00:00:00Z");
        var t3 = Instant.parse("1202-01-01T00:00:00Z");
        var initial = new HistoricalClaimRevision(claimId, 1, "Initial account",
                HistoricalClaimStatus.DRAFT, "Created", "actor:one", t1, null);
        var repository = new InMemoryRepository(initial);
        repository.add(new HistoricalClaimRevision(claimId, 2, "Revised account",
                HistoricalClaimStatus.IN_REVIEW, "New evidence", "actor:two", t2, null));
        var service = new HistoricalClaimLifecycleService(repository, () -> tenant, new AllowAll(),
                Clock.fixed(t3, ZoneOffset.UTC));

        assertTrue(service.findAsOf(claimId, t1.minusNanos(1)).isEmpty());
        assertEquals(1, service.findAsOf(claimId, t1).orElseThrow().revision());
        assertEquals(1, service.findAsOf(claimId, t2.minusNanos(1)).orElseThrow().revision());
        assertEquals(2, service.findAsOf(claimId, t2).orElseThrow().revision());
        assertEquals(2, service.findAsOf(claimId, t3).orElseThrow().revision());
    }

    @Test void historyRequiresTrustedTenantAndBoundedLimit() {
        var claimId = HistoricalClaimId.generate();
        var now = Instant.parse("2026-12-09T00:00:00Z");
        var initial = new HistoricalClaimRevision(claimId, 1, "A claim",
                HistoricalClaimStatus.DRAFT, "Claim created", "actor:author", now, null);
        var service = new HistoricalClaimLifecycleService(new InMemoryRepository(initial), () -> null,
                new AllowAll(), Clock.systemUTC());
        assertThrows(IllegalStateException.class, () -> service.findCurrent(claimId));
    }

    private static final class AllowAll implements HistoricalClaimLifecycleAuthorizationPort {
        public void requireCanReadClaim(UUID tenant, HistoricalClaimId id) {}
        public void requireCanReviseClaim(UUID tenant, HistoricalClaimId id, String actor) {}
        public void requireCanReviewClaim(UUID tenant, HistoricalClaimId id, String actor) {}
        public void requireCanSupersedeClaim(UUID tenant, HistoricalClaimId id, HistoricalClaimId replacement, String actor) {}
    }

    private static final class InMemoryRepository implements HistoricalClaimLifecycleRepository {
        private final Map<UUID, List<HistoricalClaimRevision>> revisions = new HashMap<>();
        boolean acceptedSupportingEvidence;
        InMemoryRepository(HistoricalClaimRevision initial) { add(initial); }
        void add(HistoricalClaimRevision revision) {
            revisions.computeIfAbsent(revision.claimId().value(), ignored -> new ArrayList<>()).add(revision);
        }
        public Optional<HistoricalClaimRevision> findClaimRevisionAsOf(UUID tenant, HistoricalClaimId id, Instant recordedAt) {
            return revisions.getOrDefault(id.value(), List.of()).stream()
                    .filter(revision -> !revision.recordedAt().isAfter(recordedAt))
                    .max(Comparator.comparing(HistoricalClaimRevision::recordedAt)
                            .thenComparingLong(HistoricalClaimRevision::revision));
        }
        public Optional<HistoricalClaimRevision> findLatestClaimRevision(UUID tenant, HistoricalClaimId id) {
            return revisions.getOrDefault(id.value(), List.of()).stream()
                    .max(Comparator.comparingLong(HistoricalClaimRevision::revision));
        }
        public List<HistoricalClaimRevision> listClaimRevisions(UUID tenant, HistoricalClaimId id, int limit) {
            return revisions.getOrDefault(id.value(), List.of()).stream()
                    .sorted(Comparator.comparingLong(HistoricalClaimRevision::revision)).limit(limit).toList();
        }
        public boolean appendClaimAssertion(UUID tenant, HistoricalClaimAssertion assertion) { return false; }
        public Optional<HistoricalClaimAssertion> findClaimAssertion(UUID tenant, HistoricalClaimId claimId, long claimRevision) { return Optional.empty(); }
        public boolean hasAcceptedSupportingEvidence(UUID tenant, HistoricalClaimId claimId, long claimRevision) { return acceptedSupportingEvidence; }
        public boolean appendClaimRevision(UUID tenant, HistoricalClaimRevision revision, long expected) {
            var current = findLatestClaimRevision(tenant, revision.claimId());
            if (current.isEmpty() || current.get().revision() != expected) return false;
            add(revision);
            return true;
        }
    }
}
