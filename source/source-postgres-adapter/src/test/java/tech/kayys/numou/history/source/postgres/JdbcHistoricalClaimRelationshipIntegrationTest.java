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
class JdbcHistoricalClaimRelationshipIntegrationTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("history_relations").withUsername("admin").withPassword("admin-password");
    static JdbcHistoricalSourceRepository claims;
    static JdbcHistoricalClaimRelationshipRepository relations;

    @BeforeAll static void start() throws Exception {
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword())
                .locations("classpath:db/migration").load().migrate();
        try(var c=java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
            var s=c.createStatement()) {
            s.execute("CREATE ROLE history_relation_app LOGIN PASSWORD 'history-relation-password' NOSUPERUSER NOBYPASSRLS");
            s.execute("GRANT USAGE ON SCHEMA public TO history_relation_app");
            s.execute("GRANT SELECT, INSERT ON historical_claim, historical_claim_revision TO history_relation_app");
            s.execute("GRANT SELECT, INSERT, UPDATE ON historical_claim_lifecycle_head TO history_relation_app");
            s.execute("GRANT SELECT, INSERT ON historical_claim_relation, historical_claim_contradiction_resolution TO history_relation_app");
        }
        var ds=new PGSimpleDataSource(); ds.setURL(POSTGRES.getJdbcUrl());
        ds.setUser("history_relation_app"); ds.setPassword("history-relation-password");
        claims=new JdbcHistoricalSourceRepository(ds);
        relations=new JdbcHistoricalClaimRelationshipRepository(ds);
    }

    @Test void storesExactHistoricalRevisionsAndAppendOnlyContradictionDecisions() {
        UUID tenant=UUID.randomUUID(), otherTenant=UUID.randomUUID();
        Instant now=Instant.parse("2026-12-12T00:00:00Z");
        var from=HistoricalClaim.create(HistoricalClaimId.generate(),"EVENT","event:one","Account A",now);
        var to=HistoricalClaim.create(HistoricalClaimId.generate(),"EVENT","event:two","Account B",now);
        assertTrue(claims.createClaim(tenant,from)); assertTrue(claims.createClaim(tenant,to));
        var fromRevision=claims.findLatestClaimRevision(tenant,from.id()).orElseThrow();
        var toRevision=claims.findLatestClaimRevision(tenant,to.id()).orElseThrow();
        assertTrue(claims.appendClaimRevision(tenant,fromRevision.next("Account A revised",HistoricalClaimStatus.DRAFT,
                "Clarification","editor:a",now.plusSeconds(1),null),1));
        assertTrue(claims.appendClaimRevision(tenant,toRevision.next("Account B revised",HistoricalClaimStatus.DRAFT,
                "Clarification","editor:b",now.plusSeconds(2),null),1));

        UUID relationId=UUID.randomUUID();
        var contradiction=new HistoricalClaimRelation(relationId,from.id(),1,to.id(),2,
                HistoricalClaimRelationType.CONTRADICTS,"Sources report conflicting accounts","editor:reviewer");
        assertTrue(relations.appendRelation(tenant,contradiction));
        assertEquals(contradiction,relations.findRelation(tenant,relationId).orElseThrow());
        assertTrue(relations.findRelation(otherTenant,relationId).isEmpty());
        assertFalse(relations.appendRelation(tenant,new HistoricalClaimRelation(UUID.randomUUID(),to.id(),2,from.id(),1,
                HistoricalClaimRelationType.CONTRADICTS,"Inverse duplicate","editor:reviewer")));

        var first=new ClaimContradictionResolution(relationId,1,ClaimContradictionDecision.UNRESOLVED,
                "Current evidence does not decide","editor:one",Instant.EPOCH);
        var second=new ClaimContradictionResolution(relationId,2,ClaimContradictionDecision.BOTH_REMAIN_PLAUSIBLE,
                "Independent traditions preserve both accounts","editor:two",Instant.EPOCH);
        assertTrue(relations.appendResolution(tenant,first));
        assertTrue(relations.appendResolution(tenant,second));
        var history=relations.listResolutions(tenant,relationId,20);
        assertEquals(2,history.size());
        assertEquals(ClaimContradictionDecision.UNRESOLVED,history.get(0).decision());
        assertEquals(ClaimContradictionDecision.BOTH_REMAIN_PLAUSIBLE,history.get(1).decision());
        assertTrue(history.get(0).recordedAt().isAfter(Instant.EPOCH));
        assertFalse(relations.appendResolution(tenant,second));
        assertTrue(relations.listResolutions(otherTenant,relationId,20).isEmpty());

        assertThrows(java.sql.SQLException.class,()->{
            try(var c=java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
                var p=c.prepareStatement("UPDATE historical_claim_relation SET rationale='rewritten' WHERE tenant_id=? AND relation_id=?")) {
                p.setObject(1,tenant);p.setObject(2,relationId);p.executeUpdate();
            }
        });
    }
}
