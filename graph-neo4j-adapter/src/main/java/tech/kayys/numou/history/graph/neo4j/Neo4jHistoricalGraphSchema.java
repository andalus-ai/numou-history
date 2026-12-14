package tech.kayys.numou.history.graph.neo4j;

import org.neo4j.driver.Driver;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import java.util.Objects;

/** Explicit, idempotent schema bootstrap. Run with a Neo4j principal allowed to create constraints. */
public final class Neo4jHistoricalGraphSchema {
    private static final String RELATIONSHIP_CONSTRAINT = """
        CREATE CONSTRAINT history_relationship_identity IF NOT EXISTS
        FOR (r:HistoricalRelationship)
        REQUIRE (r.scopeKey, r.relationshipId) IS UNIQUE
        """;
    private static final String ENTITY_CONSTRAINT = """
        CREATE CONSTRAINT history_entity_identity IF NOT EXISTS
        FOR (e:HistoricalEntity)
        REQUIRE (e.scopeKey, e.kind, e.entityId) IS UNIQUE
        """;
    private static final String GENERATION_CONSTRAINT = """
        CREATE CONSTRAINT history_projection_generation_identity IF NOT EXISTS
        FOR (g:HistoricalProjectionGeneration)
        REQUIRE (g.scopeKey, g.generationId) IS UNIQUE
        """;
    private static final String CLAIM_CONSTRAINT = """
        CREATE CONSTRAINT history_claim_identity IF NOT EXISTS
        FOR (c:HistoricalClaim)
        REQUIRE (c.scopeKey, c.claimId) IS UNIQUE
        """;
    private static final String CLAIM_REVISION_CONSTRAINT = """
        CREATE CONSTRAINT history_claim_revision_identity IF NOT EXISTS
        FOR (r:HistoricalClaimRevision)
        REQUIRE (r.scopeKey, r.claimId, r.revision) IS UNIQUE
        """;
    private static final String CLAIM_ASSERTION_CONSTRAINT = """
        CREATE CONSTRAINT history_claim_assertion_identity IF NOT EXISTS
        FOR (a:HistoricalClaimAssertion)
        REQUIRE (a.scopeKey, a.claimId, a.revision) IS UNIQUE
        """;
    private static final String CLAIM_RELATION_CONSTRAINT = """
        CREATE CONSTRAINT history_claim_relation_identity IF NOT EXISTS
        FOR (r:HistoricalClaimRelation)
        REQUIRE (r.scopeKey, r.relationId) IS UNIQUE
        """;
    private static final String CONTRADICTION_DECISION_CONSTRAINT = """
        CREATE CONSTRAINT history_claim_decision_identity IF NOT EXISTS
        FOR (d:HistoricalClaimContradictionDecision)
        REQUIRE (d.scopeKey, d.relationId, d.sequence) IS UNIQUE
        """;
    private static final String ACTIVE_GENERATION_CONSTRAINT = """
        CREATE CONSTRAINT history_projection_active_scope IF NOT EXISTS
        FOR (a:HistoricalProjectionActiveGeneration)
        REQUIRE a.scopeKey IS UNIQUE
        """;
    private Neo4jHistoricalGraphSchema() {}
    public static void ensure(Driver driver, String database) {
        Objects.requireNonNull(driver, "driver");
        if (database == null || database.isBlank()) throw new IllegalArgumentException("database is required");
        try (Session session = driver.session(SessionConfig.forDatabase(database))) {
            session.executeWrite(tx -> {
                tx.run(RELATIONSHIP_CONSTRAINT).consume();
                tx.run(ENTITY_CONSTRAINT).consume();
                tx.run(GENERATION_CONSTRAINT).consume();
                tx.run(ACTIVE_GENERATION_CONSTRAINT).consume();
                tx.run(CLAIM_CONSTRAINT).consume();
                tx.run(CLAIM_REVISION_CONSTRAINT).consume();
                tx.run(CLAIM_ASSERTION_CONSTRAINT).consume();
                tx.run(CLAIM_RELATION_CONSTRAINT).consume();
                tx.run(CONTRADICTION_DECISION_CONSTRAINT).consume();
                return null;
            });
        }
    }
}