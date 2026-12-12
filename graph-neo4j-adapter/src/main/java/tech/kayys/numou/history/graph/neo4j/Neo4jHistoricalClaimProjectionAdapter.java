package tech.kayys.numou.history.graph.neo4j;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.neo4j.driver.*;
import tech.kayys.numou.history.graph.application.GenerationTargetedHistoricalRelationshipProjectionPort;
import tech.kayys.numou.history.graph.spi.HistoricalProjectionOutboxStore.ClaimedProjectionEvent;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Disposable, generation-aware Neo4j read model for immutable claim revisions and their graph. */
public final class Neo4jHistoricalClaimProjectionAdapter implements GenerationTargetedHistoricalRelationshipProjectionPort {
    public static final String CLAIM_REVISION = "history.claim.revision-appended";
    public static final String ASSERTION = "history.claim.assertion-appended";
    public static final String RELATION = "history.claim.relation-appended";
    public static final String CONTRADICTION_RESOLUTION = "history.claim.contradiction-resolution-appended";
    private final Driver driver;
    private final String database;
    private final ObjectMapper mapper;

    public Neo4jHistoricalClaimProjectionAdapter(Driver driver,String database) {
        this(driver,database,new ObjectMapper());
    }
    Neo4jHistoricalClaimProjectionAdapter(Driver driver,String database,ObjectMapper mapper) {
        this.driver=Objects.requireNonNull(driver);
        if(database==null||database.isBlank())throw new IllegalArgumentException("database is required");
        this.database=database;this.mapper=Objects.requireNonNull(mapper);
    }
    @Override public void project(ClaimedProjectionEvent event){projectInternal(event,null);}
    @Override public void projectIntoGeneration(ClaimedProjectionEvent event,UUID generationId) {
        projectInternal(event,Objects.requireNonNull(generationId));
    }

    private void projectInternal(ClaimedProjectionEvent event,UUID generationId) {
        Objects.requireNonNull(event);
        if(event.schemaVersion()!=1)throw new IllegalArgumentException("Unsupported claim projection schema version: "+event.schemaVersion());
        final JsonNode p;
        try{p=mapper.readTree(event.payload());}catch(Exception e){throw new IllegalArgumentException("Invalid claim projection payload",e);}
        String type=event.eventType();
        String id;long revision;
        switch(type) {
            case CLAIM_REVISION -> {id=text(p,"claimId");revision=number(p,"revision");}
            case ASSERTION -> {id=text(p,"claim_id");revision=number(p,"claim_revision");}
            case RELATION -> {id=text(p,"relation_id");revision=1;}
            case CONTRADICTION_RESOLUTION -> {id=text(p,"relation_id");revision=number(p,"sequence");}
            default -> throw new IllegalArgumentException("Unsupported claim projection event type: "+type);
        }
        if(!id.equals(event.aggregateId().toString())||revision!=event.aggregateRevision())
            throw new IllegalArgumentException("Claim projection envelope does not match payload identity/revision");
        String payloadTenant = type.equals(CLAIM_REVISION) ? text(p,"tenantId") : text(p,"tenant_id");
        if(event.tenantId()==null || !event.tenantId().toString().equals(payloadTenant))
            throw new IllegalArgumentException("Claim projection payload tenant does not match its envelope");
        String baseScope=event.tenantId().toString();
        List<String> scopes=new ArrayList<>();
        try(Session session=driver.session(SessionConfig.forDatabase(database))) {
            session.executeWrite(tx->{
                if(generationId!=null) {
                    long writable=tx.run("""
                        MATCH (g:HistoricalProjectionGeneration {scopeKey:$scope,generationId:$generation})
                        WHERE g.status IN ['BUILDING','READY'] RETURN count(g) AS n
                        """,Values.parameters("scope",baseScope,"generation",generationId.toString()))
                        .single().get("n").asLong();
                    if(writable!=1)throw new IllegalStateException("staging generation is not writable");
                    scopes.add(baseScope+"::"+generationId);
                } else {
                    var row=tx.run("""
                        MERGE (a:HistoricalProjectionActiveGeneration {scopeKey:$scope})
                        ON CREATE SET a.lockVersion=0
                        SET a.lockVersion=a.lockVersion+1
                        WITH a
                        OPTIONAL MATCH (active:HistoricalProjectionGeneration {scopeKey:$scope,generationId:a.generationId,status:'ACTIVE'})
                        WITH a,collect(active.generationId) AS activeIds
                        OPTIONAL MATCH (building:HistoricalProjectionGeneration {scopeKey:$scope})
                        WHERE building.status IN ['BUILDING','READY']
                        RETURN activeIds[0] AS active,collect(building.generationId) AS building
                        """,Map.of("scope",baseScope)).single();
                    Value active=row.get("active");
                    scopes.add(active.isNull()?baseScope:baseScope+"::"+active.asString());
                    for(String building:row.get("building").asList(Value::asString))scopes.add(baseScope+"::"+building);
                }
                for(String scope:new LinkedHashSet<>(scopes)) {
                    switch(type) {
                        case CLAIM_REVISION -> projectRevision(tx,scope,p,event);
                        case ASSERTION -> projectAssertion(tx,scope,p,event);
                        case RELATION -> projectRelation(tx,scope,p,event);
                        case CONTRADICTION_RESOLUTION -> projectResolution(tx,scope,p,event);
                        default -> throw new IllegalArgumentException("Unsupported claim projection event type: "+type);
                    }
                }
                return null;
            });
        }
    }

    private void projectRevision(TransactionContext tx,String scope,JsonNode p,ClaimedProjectionEvent e) {
        String claim=text(p,"claimId"),subjectKind=text(p,"subjectKind"),subjectId=text(p,"subjectId");
        long revision=number(p,"revision");String hash=sha256(e.payload());
        Result r=tx.run("""
            MERGE (c:HistoricalClaim {scopeKey:$scope,claimId:$claim})
            ON CREATE SET c.subjectKind=$subjectKind,c.subjectId=$subjectId
            MERGE (v:HistoricalClaimRevision {scopeKey:$scope,claimId:$claim,revision:$revision})
            ON CREATE SET v.payloadHash=$hash
            SET v.payloadHash=coalesce(v.payloadHash,$hash)
            WITH c,v WHERE v.payloadHash=$hash AND c.subjectKind=$subjectKind AND c.subjectId=$subjectId
            SET v.statement=$statement,v.status=$status,v.changeReason=$reason,v.actorRef=$actor,
                v.recordedAt=$recordedAt,v.supersededByClaimId=$replacement
            MERGE (c)-[:HAS_REVISION]->(v)
            RETURN count(v) AS applied
            """,Values.parameters("scope",scope,"claim",claim,"subjectKind",subjectKind,"subjectId",subjectId,
                "revision",revision,"hash",hash,"statement",text(p,"statement"),"status",text(p,"status"),
                "reason",text(p,"changeReason"),"actor",text(p,"actorRef"),"recordedAt",text(p,"recordedAt"),
                "replacement",p.path("supersededByClaimId").isTextual()?p.path("supersededByClaimId").asText():null));
        assertApplied(r,"claim revision");
    }

    private void projectAssertion(TransactionContext tx,String scope,JsonNode p,ClaimedProjectionEvent e) {
        String claim=text(p,"claim_id");long revision=number(p,"claim_revision");String hash=sha256(e.payload());
        Result r=tx.run("""
            MERGE (c:HistoricalClaim {scopeKey:$scope,claimId:$claim})
            ON CREATE SET c.subjectKind=$subjectKind,c.subjectId=$subjectId
            MERGE (v:HistoricalClaimRevision {scopeKey:$scope,claimId:$claim,revision:$revision})
            MERGE (a:HistoricalClaimAssertion {scopeKey:$scope,claimId:$claim,revision:$revision})
            ON CREATE SET a.payloadHash=$hash
            WITH c,v,a WHERE a.payloadHash=$hash AND c.subjectKind=$subjectKind AND c.subjectId=$subjectId
            SET a.subjectKind=$subjectKind,a.subjectId=$subjectId,a.predicateCode=$predicate,
                a.objectKind=$objectKind,a.objectReference=$objectReference,a.objectValue=$objectValue,
                a.validTimeJson=$validTime
            MERGE (c)-[:HAS_REVISION]->(v)
            MERGE (v)-[:ASSERTS]->(a)
            RETURN count(a) AS applied
            """,Values.parameters("scope",scope,"claim",claim,"revision",revision,"hash",hash,
                "subjectKind",text(p,"subject_kind"),"subjectId",text(p,"subject_id"),
                "predicate",text(p,"predicate_code"),"objectKind",text(p,"object_kind"),
                "objectReference",nullableText(p,"object_reference"),"objectValue",nullableText(p,"object_value"),
                "validTime",validTime(p)));
        assertApplied(r,"claim assertion");
    }

    private void projectRelation(TransactionContext tx,String scope,JsonNode p,ClaimedProjectionEvent e) {
        String relation=text(p,"relation_id"),from=text(p,"from_claim_id"),to=text(p,"to_claim_id");
        long fromRevision=number(p,"from_revision"),toRevision=number(p,"to_revision");String hash=sha256(e.payload());
        Result r=tx.run("""
            MERGE (f:HistoricalClaimRevision {scopeKey:$scope,claimId:$from,revision:$fromRevision})
            MERGE (t:HistoricalClaimRevision {scopeKey:$scope,claimId:$to,revision:$toRevision})
            MERGE (r:HistoricalClaimRelation {scopeKey:$scope,relationId:$relation})
            ON CREATE SET r.payloadHash=$hash
            SET r.payloadHash=coalesce(r.payloadHash,$hash)
            WITH f,t,r WHERE r.payloadHash=$hash
            SET r.relationType=$type,r.rationale=$rationale,r.actorRef=$actor,r.recordedAt=$recordedAt,
                r.fromClaimId=$from,r.fromRevision=$fromRevision,r.toClaimId=$to,r.toRevision=$toRevision
            MERGE (f)-[edge:CLAIM_RELATION {relationId:$relation}]->(t)
            SET edge.relationType=$type
            MERGE (r)-[:FROM_REVISION]->(f)
            MERGE (r)-[:TO_REVISION]->(t)
            RETURN count(r) AS applied
            """,Values.parameters("scope",scope,"from",from,"fromRevision",fromRevision,"to",to,
                "toRevision",toRevision,"relation",relation,"hash",hash,"type",text(p,"relation_type"),
                "rationale",text(p,"rationale"),"actor",text(p,"actor_ref"),"recordedAt",text(p,"recorded_at")));
        assertApplied(r,"claim relationship");
    }

    private void projectResolution(TransactionContext tx,String scope,JsonNode p,ClaimedProjectionEvent e) {
        String relation=text(p,"relation_id");long sequence=number(p,"sequence");String hash=sha256(e.payload());
        Result r=tx.run("""
            MERGE (r:HistoricalClaimRelation {scopeKey:$scope,relationId:$relation})
            MERGE (d:HistoricalClaimContradictionDecision {scopeKey:$scope,relationId:$relation,sequence:$sequence})
            ON CREATE SET d.payloadHash=$hash
            WITH r,d WHERE d.payloadHash=$hash
            SET d.decision=$decision,d.rationale=$rationale,d.actorRef=$actor,d.recordedAt=$recordedAt
            MERGE (r)-[:HAS_DECISION]->(d)
            RETURN count(d) AS applied
            """,Values.parameters("scope",scope,"relation",relation,"sequence",sequence,"hash",hash,
                "decision",text(p,"decision"),"rationale",text(p,"rationale"),
                "actor",text(p,"actor_ref"),"recordedAt",text(p,"recorded_at")));
        assertApplied(r,"contradiction decision");
    }

    private static String validTime(JsonNode p) {
        Map<String,Object> m=new LinkedHashMap<>();
        for(String k:List.of("valid_from_year","valid_from_month","valid_from_day","valid_from_precision",
                "valid_from_calendar","valid_from_approximate","valid_from_expression","valid_through_year",
                "valid_through_month","valid_through_day","valid_through_precision","valid_through_calendar",
                "valid_through_approximate","valid_through_expression")) {
            JsonNode v=p.get(k);if(v!=null&&!v.isNull())m.put(k,v.isNumber()?v.numberValue():v.isBoolean()?v.booleanValue():v.asText());
        }
        return m.isEmpty()?null:new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(m).toString();
    }
    private static String nullableText(JsonNode p,String key){return p.path(key).isTextual()?p.path(key).asText():null;}
    private static String text(JsonNode p,String key){JsonNode n=p.get(key);if(n==null||!n.isValueNode()||n.isNull()||n.asText().isBlank())throw new IllegalArgumentException("Missing claim projection field: "+key);return n.asText();}
    private static long number(JsonNode p,String key){JsonNode n=p.get(key);if(n==null||!n.canConvertToLong())throw new IllegalArgumentException("Missing numeric claim projection field: "+key);return n.asLong();}
    private static String sha256(String payload){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    private static void assertApplied(Result r,String kind){if(!r.hasNext()||r.single().get("applied").asLong()!=1)throw new IllegalStateException("Conflicting immutable "+kind+" projection payload");}
}
