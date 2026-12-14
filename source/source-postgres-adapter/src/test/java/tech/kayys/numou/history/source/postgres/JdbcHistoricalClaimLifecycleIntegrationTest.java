package tech.kayys.numou.history.source.postgres;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tech.kayys.numou.history.source.domain.*;
import java.time.Instant;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class JdbcHistoricalClaimLifecycleIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("history_claims").withUsername("admin").withPassword("admin-password");
    static JdbcHistoricalSourceRepository repository;

    @BeforeAll static void start() throws Exception {
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration").load().migrate();
        try (var c = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var s = c.createStatement()) {
            s.execute("CREATE ROLE history_claim_app LOGIN PASSWORD 'history-claim-password' NOSUPERUSER NOBYPASSRLS");
            s.execute("GRANT USAGE ON SCHEMA public TO history_claim_app");
            s.execute("GRANT SELECT, INSERT ON historical_claim TO history_claim_app");
            s.execute("GRANT SELECT, INSERT ON historical_claim_revision TO history_claim_app");
            s.execute("GRANT SELECT, INSERT ON historical_claim_assertion TO history_claim_app");
            s.execute("GRANT SELECT, INSERT, UPDATE ON historical_claim_lifecycle_head TO history_claim_app");
        }
        var dataSource = new PGSimpleDataSource();
        dataSource.setURL(POSTGRES.getJdbcUrl());
        dataSource.setUser("history_claim_app");
        dataSource.setPassword("history-claim-password");
        repository = new JdbcHistoricalSourceRepository(dataSource);
    }

    @Test void lifecycleHistoryIsTenantScopedImmutableAndRevisionFenced() {
        UUID tenant = UUID.randomUUID(), otherTenant = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T00:00:00Z");
        var claim = HistoricalClaim.create(HistoricalClaimId.generate(), "EVENT", "event-1200",
                "A settlement was founded in 1200.", now);
        assertTrue(repository.createClaim(tenant, claim));

        var initial = repository.findLatestClaimRevision(tenant, claim.id()).orElseThrow();
        assertEquals(1, initial.revision());
        assertEquals(HistoricalClaimStatus.DRAFT, initial.status());
        assertTrue(repository.findLatestClaimRevision(otherTenant, claim.id()).isEmpty());

        var edited = initial.next("A settlement was founded around 1200.", HistoricalClaimStatus.DRAFT,
                "Clarified date precision", "actor:author", now.plusSeconds(1), null);
        assertTrue(repository.appendClaimRevision(tenant, edited, 1));
        var submitted = edited.next(edited.statement(), HistoricalClaimStatus.IN_REVIEW,
                "Submitted for review", "actor:author", now.plusSeconds(2), null);
        assertTrue(repository.appendClaimRevision(tenant, submitted, 2));
        assertFalse(repository.appendClaimRevision(tenant, submitted, 2));

        var accepted = submitted.next(submitted.statement(), HistoricalClaimStatus.ACCEPTED,
                "Evidence reviewed", "actor:editor", now.plusSeconds(3), null);
        assertTrue(repository.appendClaimRevision(tenant, accepted, 3));
        assertEquals(4, repository.listClaimRevisions(tenant, claim.id(), 20).size());
        assertEquals(edited.statement(), repository.findClaim(tenant, claim.id()).orElseThrow().statement());
        assertEquals(HistoricalClaimStatus.ACCEPTED,
                repository.findLatestClaimRevision(tenant, claim.id()).orElseThrow().status());
        assertEquals(1, repository.findClaimRevisionAsOf(tenant, claim.id(), now).orElseThrow().revision());
        assertEquals(2, repository.findClaimRevisionAsOf(tenant, claim.id(), now.plusSeconds(1)).orElseThrow().revision());
        assertEquals(3, repository.findClaimRevisionAsOf(tenant, claim.id(), now.plusSeconds(2)).orElseThrow().revision());
        assertEquals(4, repository.findClaimRevisionAsOf(tenant, claim.id(), now.plusSeconds(3)).orElseThrow().revision());
        assertTrue(repository.findClaimRevisionAsOf(otherTenant, claim.id(), now.plusSeconds(3)).isEmpty());
        assertTrue(repository.findClaimRevisionAsOf(tenant, claim.id(), now.minusSeconds(1)).isEmpty());
        var backwardsTime = new HistoricalClaimRevision(claim.id(), 5, "Backdated revision",
                HistoricalClaimStatus.ACCEPTED, "Invalid record-time regression", "actor:admin",
                now.plusSeconds(2), null);
        assertThrows(IllegalStateException.class,
                () -> repository.appendClaimRevision(tenant, backwardsTime, 4));
        assertEquals(4, repository.findLatestClaimRevision(tenant, claim.id()).orElseThrow().revision());

        assertThrows(java.sql.SQLException.class, () -> {
            try (var c = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                 var p = c.prepareStatement("UPDATE historical_claim_revision SET statement=? WHERE tenant_id=? AND claim_id=? AND revision=1")) {
                p.setString(1, "rewritten"); p.setObject(2, tenant); p.setObject(3, claim.id().value()); p.executeUpdate();
            }
        });
    }

    @Test void structuredAssertionsAreRevisionBoundTenantScopedAndAppendOnly() {
        UUID tenant = UUID.randomUUID(), otherTenant = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T00:00:00Z");
        var claim = HistoricalClaim.create(HistoricalClaimId.generate(), "PERSON", "person-structured",
                "The person held the office during the early thirteenth century.", now);
        assertTrue(repository.createClaim(tenant, claim));

        var assertion = new HistoricalClaimAssertion(claim.id(), 1, "PERSON", "person-structured",
                "HELD_OFFICE", HistoricalClaimObjectKind.ENTITY_REFERENCE, "office:governor", null,
                new tech.kayys.numou.history.chronology.domain.HistoricalDateRange(
                        tech.kayys.numou.history.chronology.domain.HistoricalDate.year(1200,
                                tech.kayys.numou.history.chronology.domain.GregorianCalendarDateConverter.ID),
                        tech.kayys.numou.history.chronology.domain.HistoricalDate.year(1210,
                                tech.kayys.numou.history.chronology.domain.GregorianCalendarDateConverter.ID)));

        assertTrue(repository.appendClaimAssertion(tenant, assertion));
        assertFalse(repository.appendClaimAssertion(tenant, assertion));
        assertEquals(assertion, repository.findClaimAssertion(tenant, claim.id(), 1).orElseThrow());
        assertTrue(repository.findClaimAssertion(otherTenant, claim.id(), 1).isEmpty());

        var mismatchedSubject = new HistoricalClaimAssertion(claim.id(), 1, "PERSON", "another-person",
                "HELD_OFFICE", HistoricalClaimObjectKind.ENTITY_REFERENCE, "office:governor", null, null);
        assertThrows(IllegalArgumentException.class,
                () -> repository.appendClaimAssertion(tenant, mismatchedSubject));

        var current = repository.findLatestClaimRevision(tenant, claim.id()).orElseThrow();
        var revised = current.next("The person held the office from 1200 to 1210.", HistoricalClaimStatus.DRAFT,
                "Clarified structured validity", "actor:author", now.plusSeconds(1), null);
        assertTrue(repository.appendClaimRevision(tenant, revised, 1));
        assertFalse(repository.appendClaimAssertion(tenant, assertion));

        var revisedAssertion = new HistoricalClaimAssertion(claim.id(), 2, "PERSON", "person-structured",
                "HELD_OFFICE", HistoricalClaimObjectKind.ENTITY_REFERENCE, "office:governor", null,
                assertion.validDuring());
        assertTrue(repository.appendClaimAssertion(tenant, revisedAssertion));
        assertEquals(revisedAssertion, repository.findClaimAssertion(tenant, claim.id(), 2).orElseThrow());

        assertThrows(java.sql.SQLException.class, () -> {
            try (var c = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                 var p = c.prepareStatement("UPDATE historical_claim_assertion SET predicate_code=? WHERE tenant_id=? AND claim_id=? AND claim_revision=1")) {
                p.setString(1, "CONTROLLED"); p.setObject(2, tenant); p.setObject(3, claim.id().value()); p.executeUpdate();
            }
        });
    }

    @Test void supersessionCannotCreateCycles() {
        UUID tenant = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-09T00:00:00Z");
        var first = HistoricalClaim.create(HistoricalClaimId.generate(), "EVENT", "event-a", "Claim A", now);
        var second = HistoricalClaim.create(HistoricalClaimId.generate(), "EVENT", "event-b", "Claim B", now);
        assertTrue(repository.createClaim(tenant, first));
        assertTrue(repository.createClaim(tenant, second));

        var firstRevision = repository.findLatestClaimRevision(tenant, first.id()).orElseThrow();
        var firstSuperseded = firstRevision.next(firstRevision.statement(), HistoricalClaimStatus.SUPERSEDED,
                "Replaced by B", "actor:editor", now.plusSeconds(1), second.id());
        assertTrue(repository.appendClaimRevision(tenant, firstSuperseded, 1));

        var secondRevision = repository.findLatestClaimRevision(tenant, second.id()).orElseThrow();
        var cycle = secondRevision.next(secondRevision.statement(), HistoricalClaimStatus.SUPERSEDED,
                "Would create a cycle", "actor:editor", now.plusSeconds(2), first.id());
        assertThrows(IllegalArgumentException.class, () -> repository.appendClaimRevision(tenant, cycle, 1));
        assertEquals(HistoricalClaimStatus.DRAFT,
                repository.findLatestClaimRevision(tenant, second.id()).orElseThrow().status());
    }
}
