package tech.kayys.numou.history.graph.neo4j;

import org.junit.jupiter.api.*;
import org.neo4j.driver.*;
import org.testcontainers.containers.Neo4jContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tech.kayys.numou.history.graph.spi.HistoricalProjectionOutboxStore.ClaimedProjectionEvent;
import java.time.Instant;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class Neo4jHistoricalClaimProjectionAdapterTest {
    @Container static final Neo4jContainer<?> NEO4J=new Neo4jContainer<>("neo4j:5.26-community").withAdminPassword("test-password");
    static Driver driver;
    static Neo4jHistoricalClaimProjectionAdapter adapter;
    @BeforeAll static void start(){
        driver=GraphDatabase.driver(NEO4J.getBoltUrl(),AuthTokens.basic("neo4j","test-password"));
        Neo4jHistoricalGraphSchema.ensure(driver,"neo4j");
        adapter=new Neo4jHistoricalClaimProjectionAdapter(driver,"neo4j");
    }
    @AfterAll static void stop(){if(driver!=null)driver.close();}

    @Test void projectsClaimRevisionAssertionRelationAndContradictionDecision() {
        UUID tenant=UUID.randomUUID(),claimA=UUID.randomUUID(),claimB=UUID.randomUUID(),relation=UUID.randomUUID();
        adapter.project(event("history.claim.revision-appended",claimA,1,tenant,
            "{\"tenantId\":\""+tenant+"\",\"claimId\":\""+claimA+"\",\"revision\":1,\"subjectKind\":\"PERSON\",\"subjectId\":\"person-a\",\"statement\":\"Account A\",\"status\":\"DRAFT\",\"changeReason\":\"created\",\"actorRef\":\"editor\",\"recordedAt\":\"2026-12-12T00:00:00Z\",\"supersededByClaimId\":null}"));
        adapter.project(event("history.claim.revision-appended",claimB,2,tenant,
            "{\"tenantId\":\""+tenant+"\",\"claimId\":\""+claimB+"\",\"revision\":2,\"subjectKind\":\"PERSON\",\"subjectId\":\"person-b\",\"statement\":\"Account B\",\"status\":\"DRAFT\",\"changeReason\":\"created\",\"actorRef\":\"editor\",\"recordedAt\":\"2026-12-12T00:00:00Z\",\"supersededByClaimId\":null}"));
        adapter.project(event("history.claim.assertion-appended",claimA,1,tenant,
            "{\"tenant_id\":\""+tenant+"\",\"claim_id\":\""+claimA+"\",\"claim_revision\":1,\"subject_kind\":\"PERSON\",\"subject_id\":\"person-a\",\"predicate_code\":\"HELD_OFFICE\",\"object_kind\":\"ENTITY_REFERENCE\",\"object_reference\":\"office:governor\",\"object_value\":null,\"valid_from_year\":1200,\"valid_from_month\":0,\"valid_from_day\":0,\"valid_from_precision\":\"YEAR\",\"valid_from_calendar\":\"gregorian\",\"valid_from_approximate\":false,\"valid_through_year\":1210,\"valid_through_month\":0,\"valid_through_day\":0,\"valid_through_precision\":\"YEAR\",\"valid_through_calendar\":\"gregorian\",\"valid_through_approximate\":false}"));
        adapter.project(event("history.claim.relation-appended",relation,1,tenant,
            "{\"tenant_id\":\""+tenant+"\",\"relation_id\":\""+relation+"\",\"from_claim_id\":\""+claimA+"\",\"from_revision\":1,\"to_claim_id\":\""+claimB+"\",\"to_revision\":2,\"relation_type\":\"CONTRADICTS\",\"rationale\":\"conflicting accounts\",\"actor_ref\":\"editor\",\"recorded_at\":\"2026-12-12T00:01:00Z\"}"));
        adapter.project(event("history.claim.contradiction-resolution-appended",relation,1,tenant,
            "{\"tenant_id\":\""+tenant+"\",\"relation_id\":\""+relation+"\",\"sequence\":1,\"decision\":\"BOTH_REMAIN_PLAUSIBLE\",\"rationale\":\"both traditions preserved\",\"actor_ref\":\"reviewer\",\"recorded_at\":\"2026-12-12T00:02:00Z\"}"));
        adapter.project(event("history.claim.contradiction-resolution-appended",relation,1,tenant,
            "{\"tenant_id\":\""+tenant+"\",\"relation_id\":\""+relation+"\",\"sequence\":1,\"decision\":\"BOTH_REMAIN_PLAUSIBLE\",\"rationale\":\"both traditions preserved\",\"actor_ref\":\"reviewer\",\"recorded_at\":\"2026-12-12T00:02:00Z\"}"));
        try(Session s=driver.session()) {
            assertEquals(2,s.run("MATCH (c:HistoricalClaim {scopeKey:$scope}) RETURN count(c) AS n",Values.parameters("scope",tenant.toString())).single().get("n").asLong());
            assertEquals(2,s.run("MATCH (v:HistoricalClaimRevision {scopeKey:$scope}) RETURN count(v) AS n",Values.parameters("scope",tenant.toString())).single().get("n").asLong());
            assertEquals(1,s.run("MATCH (:HistoricalClaimRevision {scopeKey:$scope,claimId:$claim})-[:ASSERTS]->(:HistoricalClaimAssertion {predicateCode:'HELD_OFFICE'}) RETURN count(*) AS n",Values.parameters("scope",tenant.toString(),"claim",claimA.toString())).single().get("n").asLong());
            assertEquals(1,s.run("MATCH (:HistoricalClaimRevision {scopeKey:$scope,claimId:$a})-[:CLAIM_RELATION {relationType:'CONTRADICTS'}]->(:HistoricalClaimRevision {claimId:$b}) RETURN count(*) AS n",Values.parameters("scope",tenant.toString(),"a",claimA.toString(),"b",claimB.toString())).single().get("n").asLong());
            assertEquals(1,s.run("MATCH (:HistoricalClaimRelation {scopeKey:$scope,relationId:$id})-[:HAS_DECISION]->(:HistoricalClaimContradictionDecision {sequence:1}) RETURN count(*) AS n",Values.parameters("scope",tenant.toString(),"id",relation.toString())).single().get("n").asLong());
        }
    }

    @Test void projectionIsTenantScopedAndRejectsConflictingImmutablePayload() {
        UUID claim=UUID.randomUUID(),tenantA=UUID.randomUUID(),tenantB=UUID.randomUUID();
        var first=event("history.claim.revision-appended",claim,1,tenantA,
            "{\"tenantId\":\""+tenantA+"\",\"claimId\":\""+claim+"\",\"revision\":1,\"subjectKind\":\"PERSON\",\"subjectId\":\"same-id\",\"statement\":\"Original\",\"status\":\"DRAFT\",\"changeReason\":\"created\",\"actorRef\":\"editor\",\"recordedAt\":\"2026-12-12T00:00:00Z\",\"supersededByClaimId\":null}");
        adapter.project(first);adapter.project(first);
        try(Session s=driver.session()) {
            assertEquals(1,s.run("MATCH (v:HistoricalClaimRevision {scopeKey:$scope,claimId:$id}) RETURN count(v) AS n",Values.parameters("scope",tenantA.toString(),"id",claim.toString())).single().get("n").asLong());
            assertEquals(0,s.run("MATCH (v:HistoricalClaimRevision {scopeKey:$scope,claimId:$id}) RETURN count(v) AS n",Values.parameters("scope",tenantB.toString(),"id",claim.toString())).single().get("n").asLong());
        }
        var conflicting=event("history.claim.revision-appended",claim,1,tenantA,
            "{\"tenantId\":\""+tenantA+"\",\"claimId\":\""+claim+"\",\"revision\":1,\"subjectKind\":\"PERSON\",\"subjectId\":\"same-id\",\"statement\":\"Tampered\",\"status\":\"DRAFT\",\"changeReason\":\"created\",\"actorRef\":\"editor\",\"recordedAt\":\"2026-12-12T00:00:00Z\",\"supersededByClaimId\":null}");
        assertThrows(IllegalStateException.class,()->adapter.project(conflicting));
    }

    @Test void claimProjectionWritesIntoIsolatedRebuildGeneration() {
        UUID tenant=UUID.randomUUID(),claim=UUID.randomUUID(),generation=UUID.randomUUID();
        var generations=new Neo4jHistoricalProjectionGenerationStore(driver,"neo4j");
        generations.create(tenant,generation,Instant.parse("2026-12-12T00:00:00Z"));
        var event=event("history.claim.revision-appended",claim,1,tenant,
            "{\"tenantId\":\""+tenantA+"\",\"claimId\":\""+claim+"\",\"revision\":1,\"subjectKind\":\"PERSON\",\"subjectId\":\"person-stage\",\"statement\":\"Staged claim\",\"status\":\"DRAFT\",\"changeReason\":\"created\",\"actorRef\":\"editor\",\"recordedAt\":\"2026-12-12T00:00:00Z\",\"supersededByClaimId\":null}");
        adapter.projectIntoGeneration(event,generation);
        try(Session s=driver.session()) {
            assertEquals(1,s.run("MATCH (v:HistoricalClaimRevision {scopeKey:$scope,claimId:$id}) RETURN count(v) AS n",
                Values.parameters("scope",tenant+"::"+generation,"id",claim.toString())).single().get("n").asLong());
            assertEquals(0,s.run("MATCH (v:HistoricalClaimRevision {scopeKey:$scope,claimId:$id}) RETURN count(v) AS n",
                Values.parameters("scope",tenant.toString(),"id",claim.toString())).single().get("n").asLong());
        }
    }

    private static ClaimedProjectionEvent event(String type,UUID id,long revision,UUID tenant,String payload) {
        return new ClaimedProjectionEvent(UUID.randomUUID(),"event:"+type+":"+id+":"+revision,type,1,tenant,id,revision,
            payload,Instant.parse("2026-12-12T00:00:00Z"),1,1,UUID.randomUUID(),Instant.parse("2026-12-12T00:01:00Z"));
    }
}
