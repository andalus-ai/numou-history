package tech.kayys.numou.history.source.postgres;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tech.kayys.numou.history.source.domain.*;
import tech.kayys.numou.history.source.spi.HistoricalClaimEvidenceProvenance;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
class JdbcHistoricalClaimProvenanceIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("history_provenance").withUsername("admin").withPassword("admin-password");
    static JdbcHistoricalClaimProvenanceRepository repository;

    @BeforeAll static void start() throws Exception {
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration").load().migrate();
        try (var c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var s = c.createStatement()) {
            s.execute("CREATE ROLE history_provenance_app LOGIN PASSWORD 'history-provenance-password' NOSUPERUSER NOBYPASSRLS");
            s.execute("GRANT USAGE ON SCHEMA public TO history_provenance_app");
            s.execute("GRANT SELECT ON historical_claim, historical_claim_revision, historical_claim_evidence, historical_claim_evidence_review, historical_source_revision TO history_provenance_app");
        }
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setURL(POSTGRES.getJdbcUrl());
        dataSource.setUser("history_provenance_app");
        dataSource.setPassword("history-provenance-password");
        repository = new JdbcHistoricalClaimProvenanceRepository(dataSource);
    }

    @Test void evidenceResolvesPinnedSourceRevisionAndLatestReviewForSelectedClaimRevision() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        UUID claimId = UUID.randomUUID();
        UUID evidenceId = UUID.randomUUID();
        Instant sourceTime = Instant.parse("1900-01-01T00:00:00Z");
        Instant claimTime = Instant.parse("2026-01-01T00:00:00Z");
        try (var c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            c.setAutoCommit(false);
            try (var source = c.prepareStatement("""
                    insert into historical_source(tenant_id,source_id,current_revision,status,created_at,updated_at)
                    values (?,?,1,'ACTIVE',?,?)
                    """)) {
                source.setObject(1, tenant); source.setObject(2, sourceId);
                source.setTimestamp(3, java.sql.Timestamp.from(sourceTime));
                source.setTimestamp(4, java.sql.Timestamp.from(sourceTime)); source.executeUpdate();
            }
            try (var edition = c.prepareStatement("""
                    insert into historical_source_revision
                    (tenant_id,source_id,revision,kind,status,title,canonical_uri,publisher,publication_date_text,
                     language_tag,created_at,updated_at)
                    values (?,?,1,'BOOK','ACTIVE','Original edition','https://example.org/edition-1',
                            'Archive Press','1900','en',?,?)
                    """)) {
                edition.setObject(1, tenant); edition.setObject(2, sourceId);
                edition.setTimestamp(3, java.sql.Timestamp.from(sourceTime));
                edition.setTimestamp(4, java.sql.Timestamp.from(sourceTime)); edition.executeUpdate();
            }
            try (var claim = c.prepareStatement("""
                    insert into historical_claim(tenant_id,claim_id,subject_kind,subject_id,statement,created_at,revision)
                    values (?,?, 'PERSON','person-1','A sourced historical statement',?,1)
                    """)) {
                claim.setObject(1, tenant); claim.setObject(2, claimId);
                claim.setTimestamp(3, java.sql.Timestamp.from(claimTime)); claim.executeUpdate();
            }
            try (var evidence = c.prepareStatement("""
                    insert into historical_claim_evidence
                    (tenant_id,evidence_id,claim_id,source_id,source_revision,relation,locator_type,locator,excerpt,recorded_at)
                    values (?,?,?, ?,1,'SUPPORTS','PAGE','12','Quoted passage',?)
                    """)) {
                evidence.setObject(1, tenant); evidence.setObject(2, evidenceId);
                evidence.setObject(3, claimId); evidence.setObject(4, sourceId);
                evidence.setTimestamp(5, java.sql.Timestamp.from(claimTime)); evidence.executeUpdate();
            }
            try (var review = c.prepareStatement("""
                    insert into historical_claim_evidence_review
                    (tenant_id,review_id,evidence_id,claim_id,claim_revision,decision,rationale,reviewer_ref,reviewed_at)
                    values (?,?,?,?,1,'ACCEPT','Source and locator checked','editor:1',?)
                    """)) {
                review.setObject(1, tenant); review.setObject(2, UUID.randomUUID());
                review.setObject(3, evidenceId); review.setObject(4, claimId);
                review.setTimestamp(5, java.sql.Timestamp.from(claimTime.plusSeconds(10))); review.executeUpdate();
            }
            c.commit();
        }

        var result = repository.findEvidenceProvenance(tenant, new HistoricalClaimId(claimId), 1, 10);

        assertEquals(1, result.size());
        var provenance = result.get(0);
        assertEquals(evidenceId, provenance.evidence().id());
        assertEquals(1, provenance.evidence().sourceRevision());
        assertEquals("Original edition", provenance.sourceRevision().title());
        assertEquals("https://example.org/edition-1", provenance.sourceRevision().canonicalUri());
        assertNotNull(provenance.latestReview());
        assertEquals(EvidenceReviewDecision.ACCEPT, provenance.latestReview().decision());
        assertEquals(1, provenance.latestReview().claimRevision());
        assertTrue(repository.findEvidenceProvenance(UUID.randomUUID(), new HistoricalClaimId(claimId), 1, 10).isEmpty());
    }

    @Test void queryAndProvenanceShareOneRepeatableReadSnapshot() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID sourceId = UUID.randomUUID();
        UUID claimId = UUID.randomUUID();
        UUID evidenceId = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        try (var writer = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())) {
            try (var source = writer.prepareStatement("""
                    insert into historical_source(tenant_id,source_id,current_revision,status,created_at,updated_at)
                    values (?,?,1,'ACTIVE',?,?)
                    """)) {
                source.setObject(1, tenant); source.setObject(2, sourceId);
                source.setTimestamp(3, java.sql.Timestamp.from(now));
                source.setTimestamp(4, java.sql.Timestamp.from(now)); source.executeUpdate();
            }
            try (var edition = writer.prepareStatement("""
                    insert into historical_source_revision
                    (tenant_id,source_id,revision,kind,status,title,canonical_uri,publisher,publication_date_text,
                     language_tag,created_at,updated_at)
                    values (?,?,1,'BOOK','ACTIVE','Edition','https://example.org/edition',
                            'Publisher','1900','en',?,?)
                    """)) {
                edition.setObject(1, tenant); edition.setObject(2, sourceId);
                edition.setTimestamp(3, java.sql.Timestamp.from(now));
                edition.setTimestamp(4, java.sql.Timestamp.from(now)); edition.executeUpdate();
            }
            try (var claim = writer.prepareStatement("""
                    insert into historical_claim(tenant_id,claim_id,subject_kind,subject_id,statement,created_at,revision)
                    values (?,?, 'PERSON','person-snapshot','Snapshot claim',?,1)
                    """)) {
                claim.setObject(1, tenant); claim.setObject(2, claimId);
                claim.setTimestamp(3, java.sql.Timestamp.from(now)); claim.executeUpdate();
            }
            try (var evidence = writer.prepareStatement("""
                    insert into historical_claim_evidence
                    (tenant_id,evidence_id,claim_id,source_id,source_revision,relation,locator_type,locator,excerpt,recorded_at)
                    values (?,?,?, ?,1,'SUPPORTS','PAGE','7','Snapshot excerpt',?)
                    """)) {
                evidence.setObject(1, tenant); evidence.setObject(2, evidenceId);
                evidence.setObject(3, claimId); evidence.setObject(4, sourceId);
                evidence.setTimestamp(5, java.sql.Timestamp.from(now)); evidence.executeUpdate();
            }
            try (var review = writer.prepareStatement("""
                    insert into historical_claim_evidence_review
                    (tenant_id,review_id,evidence_id,claim_id,claim_revision,decision,rationale,reviewer_ref,reviewed_at)
                    values (?,?,?,?,1,'ACCEPT','Initial review','editor:initial',?)
                    """)) {
                review.setObject(1, tenant); review.setObject(2, UUID.randomUUID());
                review.setObject(3, evidenceId); review.setObject(4, claimId);
                review.setTimestamp(5, java.sql.Timestamp.from(now)); review.executeUpdate();
            }
        }

        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setURL(POSTGRES.getJdbcUrl());
        dataSource.setUser("history_provenance_app");
        dataSource.setPassword("history-provenance-password");
        JdbcHistoricalClaimQueryReadUnitOfWork unitOfWork = new JdbcHistoricalClaimQueryReadUnitOfWork(dataSource);

        List<ClaimEvidenceReview> reviews = unitOfWork.execute(tenant, session -> {
            long watermark = session.highWaterMark();
            var hits = session.search(new tech.kayys.numou.history.source.spi.HistoricalClaimQuery(
                    null, null, null, null, null, null, null, null, 10), watermark);
            assertEquals(1, hits.size());
            assertEquals(claimId, hits.get(0).claim().id().value());

            // A concurrent committed review is newer, but invisible to this transaction's snapshot.
            try (var writer = DriverManager.getConnection(
                    POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                 var review = writer.prepareStatement("""
                    insert into historical_claim_evidence_review
                    (tenant_id,review_id,evidence_id,claim_id,claim_revision,decision,rationale,reviewer_ref,reviewed_at)
                    values (?,?,?,?,1,'REJECT','Concurrent review','editor:concurrent',?)
                    """)) {
                review.setObject(1, tenant); review.setObject(2, UUID.randomUUID());
                review.setObject(3, evidenceId); review.setObject(4, claimId);
                review.setTimestamp(5, java.sql.Timestamp.from(now.plusSeconds(30)));
                review.executeUpdate();
            } catch (java.sql.SQLException failure) {
                throw new IllegalStateException("Could not insert concurrent review fixture", failure);
            }

            return session.findEvidenceProvenance(hits, 10).get(new HistoricalClaimId(claimId))
                    .stream().map(HistoricalClaimEvidenceProvenance::latestReview).toList();
        });

        assertEquals(1, reviews.size());
        assertEquals(EvidenceReviewDecision.ACCEPT, reviews.get(0).decision());
        var afterCommit = repository.findEvidenceProvenance(tenant, new HistoricalClaimId(claimId), 1, 10);
        assertEquals(EvidenceReviewDecision.REJECT, afterCommit.get(0).latestReview().decision());
    }

    @Test void continuationExcludesClaimsCommittedAfterTheFirstPageWatermark() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID newest = UUID.randomUUID();
        UUID older = UUID.randomUUID();
        UUID late = UUID.randomUUID();
        Instant newestTime = Instant.parse("2022-01-01T00:00:00Z");
        Instant olderTime = Instant.parse("2020-01-01T00:00:00Z");
        Instant lateTime = Instant.parse("2021-01-01T00:00:00Z");
        insertClaim(tenant, newest, newestTime, "newest");
        insertClaim(tenant, older, olderTime, "older");

        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setURL(POSTGRES.getJdbcUrl());
        dataSource.setUser("history_provenance_app");
        dataSource.setPassword("history-provenance-password");
        JdbcHistoricalClaimQueryReadUnitOfWork unitOfWork = new JdbcHistoricalClaimQueryReadUnitOfWork(dataSource);
        var firstPage = unitOfWork.execute(tenant, session -> {
            long watermark = session.highWaterMark();
            var hits = session.search(new tech.kayys.numou.history.source.spi.HistoricalClaimQuery(
                    null, null, null, null, null, null, null, null, 1), watermark);
            assertEquals(2, hits.size(), "fetches one look-ahead row");
            return new tech.kayys.numou.history.source.spi.HistoricalClaimQuery.Cursor(
                    hits.get(0).revision().recordedAt(), hits.get(0).claim().id().value(), watermark);
        });
        assertEquals(newest, firstPage.claimId());

        // This row sorts between the two original rows by recorded_at, but commits after page one.
        insertClaim(tenant, late, lateTime, "late-arrival");

        var secondPage = unitOfWork.execute(tenant, session ->
                session.search(new tech.kayys.numou.history.source.spi.HistoricalClaimQuery(
                        null, null, null, null, null, null, null, firstPage, 1),
                        firstPage.snapshotSequence()));

        assertEquals(1, secondPage.size());
        assertEquals(older, secondPage.get(0).claim().id().value());
    }

    private static void insertClaim(UUID tenant, UUID claimId, Instant recordedAt, String subjectId)
            throws Exception {
        try (var writer = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var claim = writer.prepareStatement("""
                insert into historical_claim(tenant_id,claim_id,subject_kind,subject_id,statement,created_at,revision)
                values (?,?, 'PERSON', ?, ?, ?, 1)
                """)) {
            claim.setObject(1, tenant);
            claim.setObject(2, claimId);
            claim.setString(3, subjectId);
            claim.setString(4, "Statement " + subjectId);
            claim.setTimestamp(5, java.sql.Timestamp.from(recordedAt));
            claim.executeUpdate();
        }
    }

    @Test void snapshotAndSubjectQueryPlansCanUseDedicatedIndexes() throws Exception {
        try (var c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             var statement = c.createStatement()) {
            statement.execute("SET enable_seqscan = off");
            try (var plan = statement.executeQuery("""
                    EXPLAIN (COSTS OFF)
                    SELECT revision FROM historical_claim_revision
                     WHERE tenant_id='11111111-1111-1111-1111-111111111111'
                       AND claim_id='22222222-2222-2222-2222-222222222222'
                       AND record_sequence <= 900
                     ORDER BY record_sequence DESC LIMIT 1
                    """)) {
                StringBuilder output = new StringBuilder();
                while (plan.next()) output.append(plan.getString(1)).append('\\n');
                assertTrue(output.toString().contains("historical_claim_revision_snapshot_lookup_idx"), output.toString());
            }
            try (var plan = statement.executeQuery("""
                    EXPLAIN (COSTS OFF)
                    SELECT claim_id FROM historical_claim
                     WHERE tenant_id='11111111-1111-1111-1111-111111111111'
                       AND subject_kind='PERSON' AND subject_id='person-1'
                    """)) {
                StringBuilder output = new StringBuilder();
                while (plan.next()) output.append(plan.getString(1)).append('\\n');
                assertTrue(output.toString().contains("historical_claim_subject_lookup_idx"), output.toString());
            }
        }
    }

}
