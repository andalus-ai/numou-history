package tech.kayys.numou.history.source.postgres;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tech.kayys.numou.history.source.domain.*;
import java.time.Instant;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

@Testcontainers(disabledWithoutDocker = true)
class JdbcHistoricalSourceRepositoryIntegrationTest {
 @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
   .withDatabaseName("history").withUsername("admin").withPassword("admin-password");
 static JdbcHistoricalSourceRepository repository;
 static JdbcSourceIngestionRepository ingestionRepository;
 static PGSimpleDataSource appDataSource;
 @BeforeAll static void start() throws Exception {
  Flyway.configure().dataSource(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword())
    .locations("classpath:db/migration").load().migrate();
  try(var c=java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
      var s=c.createStatement()) {
   s.execute("CREATE ROLE history_app LOGIN PASSWORD 'history-password' NOSUPERUSER NOBYPASSRLS");
   s.execute("GRANT USAGE ON SCHEMA public TO history_app");
   s.execute("GRANT SELECT, INSERT, UPDATE ON historical_source TO history_app");
   s.execute("GRANT SELECT, INSERT ON historical_source_revision, historical_claim, historical_claim_revision, historical_claim_evidence, historical_claim_evidence_review, historical_source_assessment, historical_source_assessment_review, historical_source_contributor, historical_source_edition, historical_archival_holding, historical_archival_catalog_identifier, historical_source_relationship, historical_source_ingestion, historical_source_extraction TO history_app");
   s.execute("GRANT SELECT, INSERT, UPDATE ON historical_claim_lifecycle_head TO history_app");
   s.execute("GRANT SELECT, INSERT, UPDATE ON historical_source_ingestion_dispatch TO history_app");
   s.execute("GRANT SELECT, INSERT ON historical_source_ingestion_dispatch_event TO history_app");
  }
  appDataSource=new PGSimpleDataSource(); appDataSource.setURL(POSTGRES.getJdbcUrl());
  appDataSource.setUser("history_app"); appDataSource.setPassword("history-password");
  repository=new JdbcHistoricalSourceRepository(appDataSource);
  ingestionRepository=new JdbcSourceIngestionRepository(appDataSource);
 }
 @Test void persistsRevisionsClaimsAndEvidenceWithTenantIsolation() {
  UUID tenant=UUID.randomUUID(), otherTenant=UUID.randomUUID(); Instant now=Instant.parse("2026-11-07T00:00:00Z");
  var source=HistoricalSource.register(HistoricalSourceId.generate(),HistoricalSourceKind.ARCHIVAL_RECORD,
   "Archive record",null,"Original record","https://archive.example/record/7","National Archive","1945","id-ID",now);
  assertTrue(repository.register(tenant,source));
  assertEquals(source,repository.find(tenant,source.id()).orElseThrow());
  assertTrue(repository.find(otherTenant,source.id()).isEmpty());
  var revised=source.revise(HistoricalSourceKind.ARCHIVAL_RECORD,"Archive record (catalogued)",null,
   "Original record",source.canonicalUri(),"National Archive","1945","id-ID",now.plusSeconds(1));
  assertTrue(repository.revise(tenant,revised,1));
  assertFalse(repository.revise(tenant,revised,1));
  assertEquals(2,repository.find(tenant,source.id()).orElseThrow().revision());
  var archived=revised.archive(now.plusSeconds(3));
  assertTrue(repository.revise(tenant,archived,2));
  assertEquals(HistoricalSourceStatus.ARCHIVED,repository.find(tenant,source.id()).orElseThrow().status());
  var claim=HistoricalClaim.create(HistoricalClaimId.generate(),"EVENT","event-45","An event occurred.",now);
  assertTrue(repository.createClaim(tenant,claim));
  var evidence=ClaimEvidence.create(claim.id(),source.id(),archived.revision(),EvidenceRelation.SUPPORTS,
   EvidenceLocatorType.PAGE,"page 17","Quoted archival passage",now.plusSeconds(2));
  assertTrue(repository.appendEvidence(tenant,evidence));
  assertEquals(1,repository.listEvidence(tenant,claim.id(),20).size());
  assertEquals(archived.revision(),repository.listEvidence(tenant,claim.id(),20).get(0).sourceRevision());
  var acceptedEvidenceReview=ClaimEvidenceReview.create(evidence.id(),claim.id(),claim.revision(),EvidenceReviewDecision.ACCEPT,
   "Passage directly supports the claim.","actor:editor",now.plusSeconds(3));
  assertTrue(repository.appendEvidenceReview(tenant,acceptedEvidenceReview));
  assertEquals(acceptedEvidenceReview,repository.listEvidenceReviews(tenant,evidence.id(),20).get(0));
  assertTrue(repository.hasAcceptedSupportingEvidence(tenant,claim.id(),claim.revision()));
  var laterRejection=ClaimEvidenceReview.create(evidence.id(),claim.id(),claim.revision(),EvidenceReviewDecision.REJECT,
   "A provenance concern was identified.","actor:senior-editor",now.plusSeconds(2));
  assertTrue(repository.appendEvidenceReview(tenant,laterRejection));
  var reviewHistory=repository.listEvidenceReviews(tenant,evidence.id(),20);
  assertEquals(acceptedEvidenceReview.id(),reviewHistory.get(0).id());
  assertEquals(laterRejection.id(),reviewHistory.get(1).id());
  assertFalse(repository.hasAcceptedSupportingEvidence(tenant,claim.id(),claim.revision()));
  var latestClaimRevision=repository.findLatestClaimRevision(tenant,claim.id()).orElseThrow();
  var revisedClaim=latestClaimRevision.next(latestClaimRevision.statement(),HistoricalClaimStatus.DRAFT,
   "Open a new editorial revision", "actor:author", now.plusSeconds(5), null);
  assertTrue(repository.appendClaimRevision(tenant,revisedClaim,latestClaimRevision.revision()));
  var staleReview=ClaimEvidenceReview.create(evidence.id(),claim.id(),claim.revision(),EvidenceReviewDecision.ACCEPT,
   "Stale review must not attach to the newer claim revision.","actor:editor",now.plusSeconds(6));
  assertFalse(repository.appendEvidenceReview(tenant,staleReview));
  assertTrue(repository.listEvidenceReviews(otherTenant,evidence.id(),20).isEmpty());
  assertFalse(repository.hasAcceptedSupportingEvidence(otherTenant,claim.id(),claim.revision()));
  assertThrows(java.sql.SQLException.class,()->{
   try(var connection=java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
       var statement=connection.prepareStatement("update historical_claim_evidence_review set rationale=? where tenant_id=? and review_id=?")) {
    statement.setString(1,"rewritten review"); statement.setObject(2,tenant); statement.setObject(3,acceptedEvidenceReview.id()); statement.executeUpdate();
   }
  });
  assertThrows(IllegalStateException.class,()->repository.appendEvidence(tenant,
   ClaimEvidence.create(claim.id(),source.id(),archived.revision()+1,EvidenceRelation.SUPPORTS,
    EvidenceLocatorType.PAGE,"p. 18","Unknown source revision",now.plusSeconds(2))));
  assertThrows(java.sql.SQLException.class,()->{
   try(var connection=java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
       var statement=connection.prepareStatement("update historical_claim_evidence set excerpt=? where tenant_id=? and evidence_id=?")) {
    statement.setString(1,"rewritten evidence"); statement.setObject(2,tenant); statement.setObject(3,evidence.id()); statement.executeUpdate();
   }
  });
  assertTrue(repository.listEvidence(otherTenant,claim.id(),20).isEmpty());
  var assessment=SourceAssessment.create(source.id(),SourceAssessmentDimension.RELIABILITY,
   SourceAssessmentConclusion.UNCERTAIN,"The account is not independently corroborated.","numou.history.source-criticism","1.0","actor:historian-1",now.plusSeconds(4));
  assertTrue(repository.appendAssessment(tenant,assessment));
  assertEquals(assessment,repository.findAssessment(tenant,assessment.id()).orElseThrow());
  assertEquals(1,repository.listAssessments(tenant,source.id(),20).size());
  var review=SourceAssessmentReview.create(assessment.id(),SourceAssessmentReviewDecision.REQUEST_CHANGES,
   "Provide a second witness.","actor:editor-1",now.plusSeconds(5));
  assertTrue(repository.appendAssessmentReview(tenant,review));
  assertEquals(review,repository.listAssessmentReviews(tenant,assessment.id(),20).get(0));
  assertTrue(repository.listAssessments(otherTenant,source.id(),20).isEmpty());
  assertTrue(repository.listAssessmentReviews(otherTenant,assessment.id(),20).isEmpty());
  assertTrue(repository.findAssessment(otherTenant,assessment.id()).isEmpty());
  var contributor=SourceContributor.create(source.id(),"Anonymous chronicler",null,SourceContributorRole.AUTHOR,0,"Attribution uncertain");
  assertTrue(repository.appendContributor(tenant,contributor));
  assertEquals(contributor,repository.listContributors(tenant,source.id(),20).get(0));
  var edition=SourceEdition.create(source.id(),"Critical edition, volume I","Archive Press","Jakarta","c. 1920","id-ID","ISBN 978-1","https://example.org/edition/1",null,now.plusSeconds(6));
  assertTrue(repository.appendEdition(tenant,edition));
  assertEquals(edition,repository.listEditions(tenant,source.id(),20).get(0));
  var holding=ArchivalHolding.create(source.id(),"institution:national-archive","National Archive","Central Repository","Colonial Records","COL/1945/17",ArchivalHoldingType.PHYSICAL,"https://archive.example/catalog/17","Appointment required",null,now.plusSeconds(7));
  assertTrue(repository.appendHolding(tenant,holding));
  assertEquals(holding,repository.listHoldings(tenant,source.id(),20).get(0));
  assertEquals(holding,repository.findHolding(tenant,source.id(),holding.id()).orElseThrow());
  assertTrue(repository.findHolding(tenant,HistoricalSourceId.generate(),holding.id()).isEmpty());
  var catalog=ArchivalCatalogIdentifier.create(holding.id(),"LOCAL_SHELF_MARK","COL/1945/17","National Archive",now.plusSeconds(8));
  assertTrue(repository.appendCatalogIdentifier(tenant,catalog));
  assertEquals(catalog,repository.listCatalogIdentifiers(tenant,source.id(),holding.id(),20).get(0));
  assertTrue(repository.listEditions(otherTenant,source.id(),20).isEmpty());
  assertTrue(repository.listHoldings(otherTenant,source.id(),20).isEmpty());
  assertTrue(repository.listContributors(otherTenant,source.id(),20).isEmpty());
  assertTrue(repository.listCatalogIdentifiers(otherTenant,source.id(),holding.id(),20).isEmpty());
  assertTrue(repository.listCatalogIdentifiers(tenant,HistoricalSourceId.generate(),holding.id(),20).isEmpty());
  var relatedSource=HistoricalSource.register(HistoricalSourceId.generate(),HistoricalSourceKind.BOOK,"Related book",null,null,null,null,null,null,now.plusSeconds(9));
  assertTrue(repository.register(tenant,relatedSource));
  var relationship=SourceRelationship.create(source.id(),relatedSource.id(),SourceRelationshipType.CITES,EvidenceLocatorType.PAGE,"p. 17","Cited in footnote 4",now.plusSeconds(10));
  assertTrue(repository.appendSourceRelationship(tenant,relationship));
  assertEquals(relationship,repository.listOutgoingSourceRelationships(tenant,source.id(),20).get(0));
  assertEquals(relationship,repository.listIncomingSourceRelationships(tenant,relatedSource.id(),20).get(0));
  assertTrue(repository.listOutgoingSourceRelationships(otherTenant,source.id(),20).isEmpty());
  assertTrue(repository.listIncomingSourceRelationships(otherTenant,relatedSource.id(),20).isEmpty());
  assertTrue(repository.listOutgoingSourceRelationships(tenant,relatedSource.id(),20).isEmpty());
  var foreignTenantSource=HistoricalSource.register(HistoricalSourceId.generate(),HistoricalSourceKind.BOOK,"Other tenant source",null,null,null,null,null,null,now.plusSeconds(11));
  assertTrue(repository.register(otherTenant,foreignTenantSource));
  var crossTenantEvidence=ClaimEvidence.create(claim.id(),foreignTenantSource.id(),foreignTenantSource.revision(),
   EvidenceRelation.SUPPORTS,EvidenceLocatorType.PAGE,"p. 1","Must not cross tenant boundary",now.plusSeconds(13));
  assertThrows(IllegalStateException.class,()->repository.appendEvidence(tenant,crossTenantEvidence));
  var crossTenantLink=SourceRelationship.create(source.id(),foreignTenantSource.id(),SourceRelationshipType.CITES,null,null,null,now.plusSeconds(12));
  assertThrows(IllegalStateException.class,()->repository.appendSourceRelationship(tenant,crossTenantLink));
  assertThrows(java.sql.SQLException.class,()->{
   try(var connection=java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
       var statement=connection.prepareStatement("update historical_source_relationship set note=? where tenant_id=? and relationship_id=?")) {
    statement.setString(1,"rewritten"); statement.setObject(2,tenant); statement.setObject(3,relationship.id()); statement.executeUpdate();
   }
  });
  assertThrows(java.sql.SQLException.class,()->{
   try(var connection=java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
       var statement=connection.prepareStatement("update historical_archival_holding set shelfmark=? where tenant_id=? and holding_id=?")) {
    statement.setString(1,"REWRITTEN"); statement.setObject(2,tenant); statement.setObject(3,holding.id()); statement.executeUpdate();
   }
  });
  assertThrows(java.sql.SQLException.class,()->{
   try(var connection=java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
       var statement=connection.prepareStatement("update historical_source_assessment set rationale=? where tenant_id=? and assessment_id=?")) {
    statement.setString(1,"rewritten assessment"); statement.setObject(2,tenant); statement.setObject(3,assessment.id()); statement.executeUpdate();
   }
  });
 }
 @Test void duplicateSourceRegistrationReturnsConflictInsteadOfOverwriting() {
  UUID tenant=UUID.randomUUID(); Instant now=Instant.parse("2026-11-07T00:00:00Z");
  var source=HistoricalSource.register(HistoricalSourceId.generate(),HistoricalSourceKind.BOOK,"Book",null,null,null,null,null,null,now);
  assertTrue(repository.register(tenant,source)); assertFalse(repository.register(tenant,source));
 }
 @Test void ingestionAndExtractionProvenanceAreTenantScopedAndAppendOnly() {
  UUID tenant=UUID.randomUUID(), otherTenant=UUID.randomUUID();
  Instant now=Instant.parse("2026-11-18T00:00:00Z");
  var source=HistoricalSource.register(HistoricalSourceId.generate(),HistoricalSourceKind.ARCHIVAL_RECORD,
   "Digitized register",null,null,"https://archive.example/register/9", "National Archive", "1890", "id-ID",now);
  assertTrue(repository.register(tenant,source));
  String inputHash="a".repeat(64), outputHash="b".repeat(64);
  var request=SourceIngestionRequest.create(source.id(),"ingestion:archive:17",
   "document://archive/17/version/3",inputHash,"application/pdf","ocr-engine","5.4",
   "config:sha256:history-test","actor:historian",now.plusSeconds(1));
  assertTrue(ingestionRepository.appendRequest(tenant,request));
  assertEquals(request,ingestionRepository.findRequest(tenant,request.id()).orElseThrow());
  assertEquals(request,ingestionRepository.findRequestByIdempotencyKey(tenant,source.id(),request.idempotencyKey()).orElseThrow());
  assertFalse(ingestionRepository.appendRequest(tenant,request));
  assertTrue(ingestionRepository.findRequestByIdempotencyKey(otherTenant,source.id(),request.idempotencyKey()).isEmpty());

  var artifact=SourceExtractionArtifact.create(request.id(),source.id(),1,SourceExtractionStatus.SUCCEEDED,
   "document://derived/17/version/1",outputHash,"text/plain","id-ID","page:3",null,null,
   now.plusSeconds(2),now.plusSeconds(3));
  assertTrue(ingestionRepository.appendExtraction(tenant,artifact));
  assertEquals(artifact,ingestionRepository.listExtractions(tenant,request.id(),20).get(0));
  assertFalse(ingestionRepository.appendExtraction(tenant,artifact));
  assertTrue(ingestionRepository.listExtractions(otherTenant,request.id(),20).isEmpty());

  assertThrows(IllegalStateException.class,()->ingestionRepository.appendRequest(otherTenant,
   SourceIngestionRequest.create(source.id(),"ingestion:foreign","document://foreign/1",inputHash,
    "application/pdf","ocr-engine","5.4","config:sha256:foreign","actor:other",now.plusSeconds(4))));
  assertThrows(java.sql.SQLException.class,()->{
   try(var connection=java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
       var statement=connection.prepareStatement("update historical_source_ingestion set requested_by=? where tenant_id=? and ingestion_id=?")) {
    statement.setString(1,"actor:rewritten"); statement.setObject(2,tenant); statement.setObject(3,request.id()); statement.executeUpdate();
   }
  });
  assertThrows(java.sql.SQLException.class,()->{
   try(var connection=java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(),POSTGRES.getUsername(),POSTGRES.getPassword());
       var statement=connection.prepareStatement("delete from historical_source_extraction where tenant_id=? and extraction_id=?")) {
    statement.setObject(1,tenant); statement.setObject(2,artifact.id()); statement.executeUpdate();
   }
  });
 }

}
