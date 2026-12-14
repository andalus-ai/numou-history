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
class HistoricalClaimProjectionOutboxIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES=new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("history_claim_outbox").withUsername("admin").withPassword("admin-password");
    static JdbcHistoricalSourceRepository claims;
    static JdbcHistoricalClaimRelationshipRepository relations;

    @BeforeAll static void start() throws Exception {
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword())
                .locations("classpath:db/migration").load().migrate();
        try(var c=java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
            var s=c.createStatement()) {
            s.execute("CREATE ROLE history_claim_outbox_app LOGIN PASSWORD 'claim-outbox-password' NOSUPERUSER NOBYPASSRLS");
            s.execute("GRANT USAGE ON SCHEMA public TO history_claim_outbox_app");
            s.execute("GRANT SELECT, INSERT ON historical_claim,historical_claim_revision,historical_claim_assertion,historical_claim_relation,historical_claim_contradiction_resolution TO history_claim_outbox_app");
            s.execute("GRANT SELECT, INSERT, UPDATE ON historical_claim_lifecycle_head TO history_claim_outbox_app");
        }
        var ds=new PGSimpleDataSource();ds.setURL(POSTGRES.getJdbcUrl());ds.setUser("history_claim_outbox_app");ds.setPassword("claim-outbox-password");
        claims=new JdbcHistoricalSourceRepository(ds);
        relations=new JdbcHistoricalClaimRelationshipRepository(ds);
    }

    @Test void authoritativeClaimWritesAtomicallyEnqueueTypedProjectionEvents() throws Exception {
        UUID tenant=UUID.randomUUID();Instant now=Instant.parse("2026-12-12T00:00:00Z");
        var a=HistoricalClaim.create(HistoricalClaimId.generate(),"PERSON","person:a","Account A",now);
        var b=HistoricalClaim.create(HistoricalClaimId.generate(),"PERSON","person:b","Account B",now);
        assertTrue(claims.createClaim(tenant,a));assertTrue(claims.createClaim(tenant,b));

        var assertion=new HistoricalClaimAssertion(a.id(),1,"PERSON","person:a","HELD_OFFICE",
                HistoricalClaimObjectKind.ENTITY_REFERENCE,"office:governor",null,null);
        assertTrue(claims.appendClaimAssertion(tenant,assertion));
        assertFalse(claims.appendClaimAssertion(tenant,assertion));

        UUID relationId=UUID.randomUUID();
        var relation=new HistoricalClaimRelation(relationId,a.id(),1,b.id(),1,HistoricalClaimRelationType.CONTRADICTS,
                "Competing accounts","editor:one");
        assertTrue(relations.appendRelation(tenant,relation));
        assertTrue(relations.appendResolution(tenant,new ClaimContradictionResolution(relationId,1,
                ClaimContradictionDecision.BOTH_REMAIN_PLAUSIBLE,"Both accounts retained","editor:two",now)));

        try(var c=java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
            var p=c.prepareStatement("select event_type,count(*) from historical_claim_projection_outbox where tenant_id=? group by event_type")) {
            p.setObject(1,tenant);
            try(var rs=p.executeQuery()) {
                var counts=new java.util.HashMap<String,Long>();
                while(rs.next())counts.put(rs.getString(1),rs.getLong(2));
                assertEquals(2L,counts.get("history.claim.revision-appended"));
                assertEquals(1L,counts.get("history.claim.assertion-appended"));
                assertEquals(1L,counts.get("history.claim.relation-appended"));
                assertEquals(1L,counts.get("history.claim.contradiction-resolution-appended"));
            }
        }

        // Event capture shares the source transaction: a rejected duplicate cannot create another event.
        try(var c=java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
            var p=c.prepareStatement("select count(*) from historical_claim_projection_outbox where tenant_id=? and event_type='history.claim.assertion-appended'")) {
            p.setObject(1,tenant);try(var rs=p.executeQuery()){rs.next();assertEquals(1,rs.getLong(1));}
        }
    }
}
