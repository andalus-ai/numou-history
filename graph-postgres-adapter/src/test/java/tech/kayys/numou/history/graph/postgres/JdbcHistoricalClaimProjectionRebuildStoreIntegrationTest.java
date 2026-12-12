package tech.kayys.numou.history.graph.postgres;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import javax.sql.DataSource;
import java.sql.*;
import java.time.Instant;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker=true)
class JdbcHistoricalClaimProjectionRebuildStoreIntegrationTest {
    @Container static final PostgreSQLContainer<?> PG=new PostgreSQLContainer<>("postgres:16-alpine");
    static DataSource source;
    @BeforeAll static void schema() throws Exception {
        PGSimpleDataSource ds=new PGSimpleDataSource();ds.setURL(PG.getJdbcUrl());ds.setUser(PG.getUsername());ds.setPassword(PG.getPassword());source=ds;
        Flyway.configure().dataSource(source).locations("classpath:db/migration").load().migrate();
        try(Connection c=source.getConnection();Statement s=c.createStatement()) {
            s.execute("""
                CREATE TABLE historical_claim_projection_outbox(
                    projection_sequence bigint GENERATED ALWAYS AS IDENTITY UNIQUE,
                    event_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),event_key varchar(200) UNIQUE NOT NULL,
                    event_type varchar(96) NOT NULL,schema_version smallint NOT NULL,tenant_id uuid NOT NULL,
                    aggregate_id uuid NOT NULL,aggregate_revision bigint NOT NULL,payload jsonb NOT NULL,
                    occurred_at timestamptz NOT NULL,available_at timestamptz NOT NULL,
                    attempts integer NOT NULL DEFAULT 0,retry_attempts integer NOT NULL DEFAULT 0,
                    lease_owner varchar(160),lease_until timestamptz,lease_token uuid,last_error varchar(2000),
                    published_at timestamptz,dead_lettered_at timestamptz,created_at timestamptz NOT NULL DEFAULT clock_timestamp()
                )
                """);
            s.execute("ALTER TABLE historical_claim_projection_outbox ENABLE ROW LEVEL SECURITY");
            s.execute("CREATE POLICY worker_or_tenant ON historical_claim_projection_outbox USING (tenant_id=NULLIF(current_setting('numou.tenant_id',true),'')::uuid OR current_setting('numou.projection_worker',true)='true')");
        }
    }

    @Test void rebuildCursorUsesClaimOutboxHighWaterAndSourceFence() throws Exception {
        UUID tenant=UUID.randomUUID(),runId=UUID.randomUUID();
        UUID first=insertEvent(tenant,"claim:1"),second=insertEvent(tenant,"claim:2"),third=insertEvent(tenant,"claim:3");
        var store=new JdbcHistoricalProjectionRebuildStore(source,JdbcHistoricalProjectionRebuildStore.OutboxSource.CLAIMS);
        Instant now=Instant.now();
        var run=store.start(tenant,runId,now);
        assertEquals(3,run.highWaterSequence());
        assertThrows(SQLException.class,()->{
            try(Connection c=source.getConnection();PreparedStatement p=c.prepareStatement(
                    "UPDATE historical_relationship_projection_rebuild_run SET source_kind='RELATIONSHIP' WHERE run_id=?")) {
                p.setObject(1,runId);p.executeUpdate();
            }
        });
        var page=store.nextPage(tenant,runId,2);
        assertEquals(2,page.size());
        assertEquals("claim:1",page.get(0).eventKey());
        assertEquals("claim:2",page.get(1).eventKey());
        assertTrue(store.advanceFenced(tenant,runId,0,page.get(1).sequence(),run.lifecycleVersion(),now.plusSeconds(1)));
        var latest=store.find(tenant,runId).orElseThrow();
        assertEquals(1,latest.lifecycleVersion());
        var finalPage=store.nextPage(tenant,runId,2);
        assertEquals(1,finalPage.size());
        assertEquals("claim:3",finalPage.get(0).eventKey());
        assertTrue(store.advanceFenced(tenant,runId,latest.cursorSequence(),finalPage.get(0).sequence(),latest.lifecycleVersion(),now.plusSeconds(2)));
        var finalRun=store.find(tenant,runId).orElseThrow();
        assertTrue(store.completeFenced(tenant,runId,finalRun.cursorSequence(),finalRun.lifecycleVersion(),now.plusSeconds(3)));
        assertEquals(0,store.nextPage(tenant,runId,10).size());
        assertNotNull(first);assertNotNull(second);assertNotNull(third);
    }

    @Test void sameRunIdCannotBeReusedAcrossDifferentOutboxStreams() {
        UUID tenant=UUID.randomUUID(),runId=UUID.randomUUID();
        var claims=new JdbcHistoricalProjectionRebuildStore(source,JdbcHistoricalProjectionRebuildStore.OutboxSource.CLAIMS);
        var relationships=new JdbcHistoricalProjectionRebuildStore(source,JdbcHistoricalProjectionRebuildStore.OutboxSource.RELATIONSHIPS);
        claims.start(tenant,runId,Instant.now());
        assertTrue(relationships.find(tenant,runId).isEmpty());
    }

    private static UUID insertEvent(UUID tenant,String key) throws Exception {
        UUID id=UUID.randomUUID();
        try(Connection c=source.getConnection();PreparedStatement p=c.prepareStatement("""
            INSERT INTO historical_claim_projection_outbox(event_key,event_type,schema_version,tenant_id,aggregate_id,
                aggregate_revision,payload,occurred_at,available_at)
            VALUES(?, 'history.claim.revision-appended',1,?,?,1,'{"claimId":"fixture","revision":1}'::jsonb,?,?)
            """)) {
            p.setString(1,key);p.setObject(2,tenant);p.setObject(3,id);
            Timestamp now=Timestamp.from(Instant.now());p.setTimestamp(4,now);p.setTimestamp(5,now);p.executeUpdate();
        }
        return id;
    }
}
