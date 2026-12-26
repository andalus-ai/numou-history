package tech.kayys.numou.history.graph.postgres;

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
class JdbcHistoricalClaimProjectionOutboxStoreIntegrationTest {
    @Container static final PostgreSQLContainer<?> PG=new PostgreSQLContainer<>("postgres:16-alpine");
    static DataSource source;
    @BeforeAll static void schema() throws Exception {
        PGSimpleDataSource ds=new PGSimpleDataSource();ds.setURL(PG.getJdbcUrl());ds.setUser(PG.getUsername());ds.setPassword(PG.getPassword());source=ds;
        try(Connection c=source.getConnection();Statement s=c.createStatement()) {
            s.execute("""
                CREATE TABLE historical_claim_projection_outbox(
                    event_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),event_key varchar(200) UNIQUE NOT NULL,
                    event_type varchar(96) NOT NULL,schema_version smallint NOT NULL,tenant_id uuid NOT NULL,
                    aggregate_id uuid NOT NULL,aggregate_revision bigint NOT NULL,payload jsonb NOT NULL,
                    occurred_at timestamptz NOT NULL,available_at timestamptz NOT NULL,
                    attempts integer NOT NULL DEFAULT 0,retry_attempts integer NOT NULL DEFAULT 0,
                    lease_owner varchar(160),lease_until timestamptz,lease_token uuid,last_error varchar(2000),
                    published_at timestamptz,dead_lettered_at timestamptz,created_at timestamptz NOT NULL DEFAULT clock_timestamp()
                )
                """);
            s.execute("CREATE TABLE historical_claim_projection_replay_audit(replay_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),event_id uuid NOT NULL REFERENCES historical_claim_projection_outbox(event_id),actor_id uuid NOT NULL,lifetime_attempts integer NOT NULL,replayed_at timestamptz NOT NULL)");
            s.execute("ALTER TABLE historical_claim_projection_outbox ENABLE ROW LEVEL SECURITY");
            s.execute("CREATE POLICY worker_policy ON historical_claim_projection_outbox USING (current_setting('numou.projection_worker',true)='true')");
            s.execute("ALTER TABLE historical_claim_projection_replay_audit ENABLE ROW LEVEL SECURITY");
            s.execute("CREATE POLICY worker_audit_policy ON historical_claim_projection_replay_audit USING (current_setting('numou.projection_worker',true)='true') WITH CHECK (current_setting('numou.projection_worker',true)='true')");
        }
    }

    @Test void claimsWithLeaseFencingAndAcknowledgesOnlyCurrentToken() throws Exception {
        UUID aggregate=insertEvent();var store=new JdbcHistoricalClaimProjectionOutboxStore(source);Instant now=Instant.now();
        var first=store.claimDue("claim-worker-a",now,now.plusSeconds(1),10).stream().filter(e->e.aggregateId().equals(aggregate)).findFirst().orElseThrow();
        assertFalse(store.markPublished(first.eventId(),UUID.randomUUID(),now));
        var second=store.claimDue("claim-worker-b",now.plusSeconds(2),now.plusSeconds(30),10).stream().filter(e->e.eventId().equals(first.eventId())).findFirst().orElseThrow();
        assertNotEquals(first.leaseToken(),second.leaseToken());
        assertFalse(store.markPublished(first.eventId(),first.leaseToken(),now.plusSeconds(2)));
        assertTrue(store.markPublished(second.eventId(),second.leaseToken(),now.plusSeconds(3)));
    }

    @Test void retriesDeadLettersAndAuditsManualReplay() throws Exception {
        UUID aggregate=insertEvent();var store=new JdbcHistoricalClaimProjectionOutboxStore(source);Instant now=Instant.now();
        var event=store.claimDue("claim-worker",now,now.plusSeconds(30),10).stream().filter(e->e.aggregateId().equals(aggregate)).findFirst().orElseThrow();
        assertTrue(store.scheduleRetry(event.eventId(),event.leaseToken(),now.plusSeconds(10),"temporary",now));
        var retry=store.claimDue("claim-worker",now.plusSeconds(11),now.plusSeconds(30),10).stream().filter(e->e.aggregateId().equals(aggregate)).findFirst().orElseThrow();
        assertTrue(store.markDead(retry.eventId(),retry.leaseToken(),"permanent",now.plusSeconds(12)));
        assertEquals(1,store.listDead(20).stream().filter(e->e.eventId().equals(event.eventId())).count());
        assertTrue(store.requeueDead(event.eventId(),UUID.randomUUID(),now.plusSeconds(13)));
        try(Connection c=source.getConnection();PreparedStatement p=c.prepareStatement("select attempts,retry_attempts,dead_lettered_at from historical_claim_projection_outbox where event_id=?")) {
            p.setObject(1,event.eventId());try(ResultSet rs=p.executeQuery()){rs.next();assertEquals(2,rs.getInt(1));assertEquals(0,rs.getInt(2));assertNull(rs.getTimestamp(3));}
        }
        try(Connection c=source.getConnection();PreparedStatement p=c.prepareStatement("select count(*) from historical_claim_projection_replay_audit where event_id=?")) {
            p.setObject(1,event.eventId());try(ResultSet rs=p.executeQuery()){rs.next();assertEquals(1,rs.getInt(1));}
        }
    }

    private static UUID insertEvent() throws Exception {
        UUID aggregate=UUID.randomUUID();
        try(Connection c=source.getConnection();PreparedStatement p=c.prepareStatement("""
            INSERT INTO historical_claim_projection_outbox(event_key,event_type,schema_version,tenant_id,aggregate_id,
                aggregate_revision,payload,occurred_at,available_at)
            VALUES(?, 'history.claim.revision-appended',1,?,?,1,'{"claimId":"fixture","revision":1}'::jsonb,?,?)
            """)) {
            p.setString(1,"claim-event:"+aggregate);p.setObject(2,UUID.randomUUID());p.setObject(3,aggregate);
            Timestamp now=Timestamp.from(Instant.now());p.setTimestamp(4,now);p.setTimestamp(5,now);p.executeUpdate();
        }
        return aggregate;
    }
}
