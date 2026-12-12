package tech.kayys.numou.history.source.application;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.history.source.domain.*;
import tech.kayys.numou.history.source.spi.HistoricalClaimLifecycleRepository;
import tech.kayys.numou.history.source.spi.HistoricalSourceRepository;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class HistoricalClaimAssertionServiceTest {
    @Test
    void attachesOnlyToCurrentRevisionAndImmutableClaimSubject() {
        UUID tenant = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-12T00:00:00Z");
        HistoricalClaim claim = HistoricalClaim.create(HistoricalClaimId.generate(),
                "PERSON", "person-1", "The person held an office.", now);
        HistoricalClaimRevision current = HistoricalClaimRevision.initial(claim, "actor:author");
        AtomicReference<HistoricalClaimAssertion> persisted = new AtomicReference<>();

        HistoricalSourceRepository sources = (HistoricalSourceRepository) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{HistoricalSourceRepository.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("findClaim")) return Optional.of(claim);
                    throw new UnsupportedOperationException(method.getName());
                });
        HistoricalClaimLifecycleRepository lifecycle = (HistoricalClaimLifecycleRepository) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{HistoricalClaimLifecycleRepository.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("findLatestClaimRevision")) return Optional.of(current);
                    if (method.getName().equals("appendClaimAssertion")) {
                        persisted.set((HistoricalClaimAssertion) args[1]);
                        return true;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        HistoricalClaimLifecycleAuthorizationPort authorization = new HistoricalClaimLifecycleAuthorizationPort() {
            public void requireCanReadClaim(UUID t, HistoricalClaimId id) { assertEquals(tenant, t); }
            public void requireCanReviseClaim(UUID t, HistoricalClaimId id, String actor) {
                assertEquals(tenant, t); assertEquals("actor:author", actor);
            }
            public void requireCanReviewClaim(UUID t, HistoricalClaimId id, String actor) { fail("unexpected review"); }
            public void requireCanSupersedeClaim(UUID t, HistoricalClaimId id, HistoricalClaimId replacement, String actor) {
                fail("unexpected supersession");
            }
        };

        var service = new HistoricalClaimAssertionService(sources, lifecycle, () -> tenant, authorization);
        var assertion = new HistoricalClaimAssertion(claim.id(), 1, "PERSON", "person-1",
                "HELD_OFFICE", HistoricalClaimObjectKind.ENTITY_REFERENCE,
                "office:governor", null, null);

        assertEquals(assertion, service.attach(assertion, "actor:author"));
        assertEquals(assertion, persisted.get());
    }

    @Test
    void rejectsStaleRevisionBeforePersistence() {
        UUID tenant = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-12T00:00:00Z");
        HistoricalClaim claim = HistoricalClaim.create(HistoricalClaimId.generate(),
                "PERSON", "person-1", "The person held an office.", now);
        HistoricalClaimRevision current = HistoricalClaimRevision.initial(claim, "actor:author");
        var sources = (HistoricalSourceRepository) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{HistoricalSourceRepository.class},
                (proxy, method, args) -> method.getName().equals("findClaim") ? Optional.of(claim) : null);
        var lifecycle = (HistoricalClaimLifecycleRepository) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{HistoricalClaimLifecycleRepository.class},
                (proxy, method, args) -> method.getName().equals("findLatestClaimRevision") ? Optional.of(current) : null);
        var authorization = new HistoricalClaimLifecycleAuthorizationPort() {
            public void requireCanReadClaim(UUID t, HistoricalClaimId id) { }
            public void requireCanReviseClaim(UUID t, HistoricalClaimId id, String actor) { }
            public void requireCanReviewClaim(UUID t, HistoricalClaimId id, String actor) { }
            public void requireCanSupersedeClaim(UUID t, HistoricalClaimId id, HistoricalClaimId replacement, String actor) { }
        };
        var service = new HistoricalClaimAssertionService(sources, lifecycle, () -> tenant, authorization);
        var stale = new HistoricalClaimAssertion(claim.id(), 2, "PERSON", "person-1",
                "HELD_OFFICE", HistoricalClaimObjectKind.LITERAL, null, "Governor", null);

        assertThrows(HistoricalSourceConflictException.class, () -> service.attach(stale, "actor:author"));
    }
}
