package tech.kayys.numou.history.source.application;

import tech.kayys.numou.history.source.domain.*;
import tech.kayys.numou.history.source.spi.HistoricalSourceRepository;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Tenant-authorized source catalog, claim registry and evidence association use cases. */
public final class HistoricalSourceService {
 private final HistoricalSourceRepository repository;
 private final HistoricalSourceTenantContext tenantContext;
 private final HistoricalSourceAuthorizationPort authorization;
 private final Clock clock;
 public HistoricalSourceService(HistoricalSourceRepository repository, HistoricalSourceTenantContext tenantContext,
   HistoricalSourceAuthorizationPort authorization, Clock clock) {
  this.repository=Objects.requireNonNull(repository); this.tenantContext=Objects.requireNonNull(tenantContext);
  this.authorization=Objects.requireNonNull(authorization); this.clock=Objects.requireNonNull(clock);
 }
 public HistoricalSource register(HistoricalSourceKind kind,String title,String subtitle,String description,
   String canonicalUri,String publisher,String publicationDateText,String languageTag) {
  var tenant=requireTenant(); authorization.requireCanRegisterSource(tenant);
  var source=HistoricalSource.register(HistoricalSourceId.generate(),kind,title,subtitle,description,canonicalUri,
    publisher,publicationDateText,languageTag,clock.instant());
  if(!repository.register(tenant,source)) throw new HistoricalSourceConflictException("Source identity already exists");
  return source;
 }
 public Optional<HistoricalSource> find(HistoricalSourceId id) {
  var tenant=requireTenant(); Objects.requireNonNull(id); authorization.requireCanReadSource(tenant,id);
  return repository.find(tenant,id);
 }
 public List<HistoricalSource> list(int limit) {
  var tenant=requireTenant(); validateLimit(limit);
  var sources=repository.list(tenant,limit);
  sources.forEach(source->authorization.requireCanReadSource(tenant,source.id()));
  return List.copyOf(sources);
 }
 public HistoricalSource revise(HistoricalSourceId id,long expectedRevision,HistoricalSourceKind kind,String title,
   String subtitle,String description,String canonicalUri,String publisher,String publicationDateText,String languageTag) {
  var tenant=requireTenant(); Objects.requireNonNull(id); authorization.requireCanReviseSource(tenant,id);
  var current=repository.find(tenant,id).orElseThrow(()->new IllegalArgumentException("Historical source not found"));
  if(current.revision()!=expectedRevision) throw new HistoricalSourceConflictException("Source revision changed; reload before retrying");
  var revised=current.revise(kind,title,subtitle,description,canonicalUri,publisher,publicationDateText,languageTag,clock.instant());
  if(!repository.revise(tenant,revised,expectedRevision)) throw new HistoricalSourceConflictException("Source revision changed concurrently");
  return revised;
 }
 public HistoricalSource archive(HistoricalSourceId id,long expectedRevision) {
  var tenant=requireTenant(); Objects.requireNonNull(id); authorization.requireCanReviseSource(tenant,id);
  var current=repository.find(tenant,id).orElseThrow(()->new IllegalArgumentException("Historical source not found"));
  if(current.revision()!=expectedRevision) throw new HistoricalSourceConflictException("Source revision changed; reload before retrying");
  var archived=current.archive(clock.instant());
  if(archived==current) return current;
  if(!repository.revise(tenant,archived,expectedRevision)) throw new HistoricalSourceConflictException("Source revision changed concurrently");
  return archived;
 }
 public HistoricalClaim createClaim(String subjectKind,String subjectId,String statement) {
  var tenant=requireTenant(); authorization.requireCanCreateClaim(tenant);
  authorization.requireCanReferenceSubject(tenant,subjectKind,subjectId);
  var claim=HistoricalClaim.create(HistoricalClaimId.generate(),subjectKind,subjectId,statement,clock.instant());
  if(!repository.createClaim(tenant,claim)) throw new HistoricalSourceConflictException("Claim identity already exists");
  return claim;
 }
 public Optional<HistoricalClaim> findClaim(HistoricalClaimId id) {
  var tenant=requireTenant(); Objects.requireNonNull(id); authorization.requireCanReadClaim(tenant,id);
  return repository.findClaim(tenant,id);
 }
 public ClaimEvidence attachEvidence(HistoricalClaimId claimId,HistoricalSourceId sourceId,EvidenceRelation relation,
   EvidenceLocatorType locatorType,String locator,String excerpt) {
  var tenant=requireTenant(); Objects.requireNonNull(claimId); Objects.requireNonNull(sourceId);
  authorization.requireCanAttachEvidence(tenant,claimId,sourceId);
  if(repository.findClaim(tenant,claimId).isEmpty()) throw new IllegalArgumentException("Historical claim not found");
  var source=repository.find(tenant,sourceId).orElseThrow(()->new IllegalArgumentException("Historical source not found"));
  var evidence=ClaimEvidence.create(claimId,sourceId,source.revision(),relation,locatorType,locator,excerpt,clock.instant());
  if(!repository.appendEvidence(tenant,evidence)) throw new HistoricalSourceConflictException("Evidence could not be appended");
  return evidence;
 }
 public List<ClaimEvidence> listEvidence(HistoricalClaimId claimId,int limit) {
  var tenant=requireTenant(); Objects.requireNonNull(claimId); validateLimit(limit);
  authorization.requireCanReadClaim(tenant,claimId);
  if(repository.findClaim(tenant,claimId).isEmpty()) return List.of();
  var items=repository.listEvidence(tenant,claimId,limit);
  items.forEach(item->authorization.requireCanReadSource(tenant,item.sourceId()));
  return List.copyOf(items);
 }
 public ClaimEvidenceReview reviewEvidence(HistoricalClaimId claimId, UUID evidenceId, long expectedClaimRevision,
   EvidenceReviewDecision decision, String rationale, String reviewerRef) {
  var tenant=requireTenant(); Objects.requireNonNull(claimId); Objects.requireNonNull(evidenceId);
  authorization.requireCanReviewEvidence(tenant,claimId,evidenceId,reviewerRef);
  var claim=repository.findClaim(tenant,claimId).orElseThrow(()->new IllegalArgumentException("Historical claim not found"));
  if(claim.revision()!=expectedClaimRevision)
   throw new HistoricalSourceConflictException("Claim revision changed; reload before reviewing evidence");
  var evidence=repository.listEvidence(tenant,claimId,200).stream()
   .filter(item->item.id().equals(evidenceId)).findFirst()
   .orElseThrow(()->new IllegalArgumentException("Evidence does not belong to claim"));
  var review=ClaimEvidenceReview.create(evidenceId,claimId,expectedClaimRevision,decision,rationale,reviewerRef,clock.instant());
  if(!repository.appendEvidenceReview(tenant,review))
   throw new HistoricalSourceConflictException("Evidence review could not be appended");
  return review;
 }
 public List<ClaimEvidenceReview> listEvidenceReviews(HistoricalClaimId claimId, UUID evidenceId, int limit) {
  var tenant=requireTenant(); Objects.requireNonNull(claimId); Objects.requireNonNull(evidenceId); validateLimit(limit);
  authorization.requireCanReadClaim(tenant,claimId);
  if(repository.findClaim(tenant,claimId).isEmpty()) return List.of();
  boolean belongs=repository.listEvidence(tenant,claimId,200).stream().anyMatch(item->item.id().equals(evidenceId));
  if(!belongs) return List.of();
  return List.copyOf(repository.listEvidenceReviews(tenant,evidenceId,limit));
 }
 public SourceAssessment assessSource(HistoricalSourceId sourceId, SourceAssessmentDimension dimension,
   SourceAssessmentConclusion conclusion, String rationale, String methodologyId, String methodologyVersion, String assessorRef) {
  var tenant=requireTenant(); Objects.requireNonNull(sourceId);
  authorization.requireCanAssessSource(tenant,sourceId,assessorRef);
  if(repository.find(tenant,sourceId).isEmpty()) throw new IllegalArgumentException("Historical source not found");
  var assessment=SourceAssessment.create(sourceId,dimension,conclusion,rationale,methodologyId,methodologyVersion,assessorRef,clock.instant());
  if(!repository.appendAssessment(tenant,assessment)) throw new HistoricalSourceConflictException("Assessment could not be appended");
  return assessment;
 }
 public List<SourceAssessment> listAssessments(HistoricalSourceId sourceId,int limit) {
  var tenant=requireTenant(); Objects.requireNonNull(sourceId); validateLimit(limit);
  authorization.requireCanReadSource(tenant,sourceId);
  if(repository.find(tenant,sourceId).isEmpty()) return List.of();
  return List.copyOf(repository.listAssessments(tenant,sourceId,limit));
 }
 public SourceAssessmentReview reviewAssessment(HistoricalSourceId sourceId, UUID assessmentId,
   SourceAssessmentReviewDecision decision,String rationale,String reviewerRef) {
  var tenant=requireTenant(); Objects.requireNonNull(sourceId); Objects.requireNonNull(assessmentId);
  authorization.requireCanReviewSourceAssessment(tenant,sourceId,assessmentId,reviewerRef);
  var assessment=repository.findAssessment(tenant,assessmentId).orElseThrow(()->new IllegalArgumentException("Source assessment not found"));
  if(!assessment.sourceId().equals(sourceId)) throw new IllegalArgumentException("Assessment does not belong to source");
  var review=SourceAssessmentReview.create(assessmentId,decision,rationale,reviewerRef,clock.instant());
  if(!repository.appendAssessmentReview(tenant,review)) throw new HistoricalSourceConflictException("Review could not be appended");
  return review;
 }
 public List<SourceAssessmentReview> listAssessmentReviews(HistoricalSourceId sourceId,UUID assessmentId,int limit) {
  var tenant=requireTenant(); Objects.requireNonNull(sourceId); Objects.requireNonNull(assessmentId); validateLimit(limit);
  authorization.requireCanReadSource(tenant,sourceId);
  var assessment=repository.findAssessment(tenant,assessmentId);
  if(assessment.isEmpty() || !assessment.get().sourceId().equals(sourceId)) return List.of();
  return List.copyOf(repository.listAssessmentReviews(tenant,assessmentId,limit));
 }
 public SourceContributor addContributor(HistoricalSourceId sourceId,String displayName,String authorityRef,SourceContributorRole role,int sequence,String note) {
  var tenant=requireTenant(); Objects.requireNonNull(sourceId); authorization.requireCanManageSourceBibliography(tenant,sourceId);
  if(repository.find(tenant,sourceId).isEmpty()) throw new IllegalArgumentException("Historical source not found");
  var contributor=SourceContributor.create(sourceId,displayName,authorityRef,role,sequence,note);
  if(!repository.appendContributor(tenant,contributor)) throw new HistoricalSourceConflictException("Contributor attribution could not be appended");
  return contributor;
 }
 public List<SourceContributor> listContributors(HistoricalSourceId sourceId,int limit) {
  var tenant=requireTenant(); Objects.requireNonNull(sourceId); validateLimit(limit); authorization.requireCanReadSourceBibliography(tenant,sourceId);
  if(repository.find(tenant,sourceId).isEmpty()) return List.of(); return List.copyOf(repository.listContributors(tenant,sourceId,limit));
 }
 public SourceEdition addEdition(HistoricalSourceId sourceId,String designation,String publisher,String place,String date,String language,String identifier,String uri,String notes) {
  var tenant=requireTenant(); Objects.requireNonNull(sourceId); authorization.requireCanManageSourceBibliography(tenant,sourceId);
  if(repository.find(tenant,sourceId).isEmpty()) throw new IllegalArgumentException("Historical source not found");
  var edition=SourceEdition.create(sourceId,designation,publisher,place,date,language,identifier,uri,notes,clock.instant());
  if(!repository.appendEdition(tenant,edition)) throw new HistoricalSourceConflictException("Source edition could not be appended"); return edition;
 }
 public List<SourceEdition> listEditions(HistoricalSourceId sourceId,int limit) {
  var tenant=requireTenant(); Objects.requireNonNull(sourceId); validateLimit(limit); authorization.requireCanReadSourceBibliography(tenant,sourceId);
  if(repository.find(tenant,sourceId).isEmpty()) return List.of(); return List.copyOf(repository.listEditions(tenant,sourceId,limit));
 }
 public ArchivalHolding addHolding(HistoricalSourceId sourceId,String institutionRef,String institutionName,String repositoryName,String collectionName,String shelfmark,ArchivalHoldingType type,String catalogUri,String accessConditions,String notes) {
  var tenant=requireTenant(); Objects.requireNonNull(sourceId); authorization.requireCanManageSourceBibliography(tenant,sourceId);
  if(repository.find(tenant,sourceId).isEmpty()) throw new IllegalArgumentException("Historical source not found");
  var holding=ArchivalHolding.create(sourceId,institutionRef,institutionName,repositoryName,collectionName,shelfmark,type,catalogUri,accessConditions,notes,clock.instant());
  if(!repository.appendHolding(tenant,holding)) throw new HistoricalSourceConflictException("Archival holding could not be appended"); return holding;
 }
 public List<ArchivalHolding> listHoldings(HistoricalSourceId sourceId,int limit) {
  var tenant=requireTenant(); Objects.requireNonNull(sourceId); validateLimit(limit); authorization.requireCanReadSourceBibliography(tenant,sourceId);
  if(repository.find(tenant,sourceId).isEmpty()) return List.of(); return List.copyOf(repository.listHoldings(tenant,sourceId,limit));
 }
 public ArchivalCatalogIdentifier addCatalogIdentifier(HistoricalSourceId sourceId,UUID holdingId,String scheme,String value,String authority) {
  var tenant=requireTenant(); Objects.requireNonNull(sourceId); Objects.requireNonNull(holdingId); authorization.requireCanManageSourceBibliography(tenant,sourceId);
  var holding=repository.findHolding(tenant,sourceId,holdingId).orElseThrow(()->new IllegalArgumentException("Archival holding not found for source"));
  var identifier=ArchivalCatalogIdentifier.create(holding.id(),scheme,value,authority,clock.instant());
  if(!repository.appendCatalogIdentifier(tenant,identifier)) throw new HistoricalSourceConflictException("Catalog identifier could not be appended"); return identifier;
 }
 public List<ArchivalCatalogIdentifier> listCatalogIdentifiers(HistoricalSourceId sourceId,UUID holdingId,int limit) {
  var tenant=requireTenant(); Objects.requireNonNull(sourceId); Objects.requireNonNull(holdingId); validateLimit(limit); authorization.requireCanReadSourceBibliography(tenant,sourceId);
  if(repository.find(tenant,sourceId).isEmpty()) return List.of();
  return List.copyOf(repository.listCatalogIdentifiers(tenant,sourceId,holdingId,limit));
 }
 public SourceRelationship relateSources(HistoricalSourceId sourceId,HistoricalSourceId relatedSourceId,SourceRelationshipType relation,EvidenceLocatorType locatorType,String locator,String note) {
  var tenant=requireTenant(); Objects.requireNonNull(sourceId); Objects.requireNonNull(relatedSourceId);
  authorization.requireCanManageSourceBibliography(tenant,sourceId); authorization.requireCanManageSourceBibliography(tenant,relatedSourceId);
  if(repository.find(tenant,sourceId).isEmpty()) throw new IllegalArgumentException("Source not found");
  if(repository.find(tenant,relatedSourceId).isEmpty()) throw new IllegalArgumentException("Related source not found");
  var relationship=SourceRelationship.create(sourceId,relatedSourceId,relation,locatorType,locator,note,clock.instant());
  if(!repository.appendSourceRelationship(tenant,relationship)) throw new HistoricalSourceConflictException("Source relationship could not be appended");
  return relationship;
 }
 public List<SourceRelationship> listOutgoingSourceRelationships(HistoricalSourceId sourceId,int limit) {
  var tenant=requireTenant(); Objects.requireNonNull(sourceId); validateLimit(limit); authorization.requireCanReadSourceBibliography(tenant,sourceId);
  if(repository.find(tenant,sourceId).isEmpty()) return List.of();
  var items=repository.listOutgoingSourceRelationships(tenant,sourceId,limit);
  items.forEach(x->authorization.requireCanReadSourceBibliography(tenant,x.relatedSourceId()));
  return List.copyOf(items);
 }
 public List<SourceRelationship> listIncomingSourceRelationships(HistoricalSourceId sourceId,int limit) {
  var tenant=requireTenant(); Objects.requireNonNull(sourceId); validateLimit(limit); authorization.requireCanReadSourceBibliography(tenant,sourceId);
  if(repository.find(tenant,sourceId).isEmpty()) return List.of();
  var items=repository.listIncomingSourceRelationships(tenant,sourceId,limit);
  items.forEach(x->authorization.requireCanReadSourceBibliography(tenant,x.sourceId()));
  return List.copyOf(items);
 }
 private java.util.UUID requireTenant() { return Objects.requireNonNull(tenantContext.requireTenantId(),"trusted tenant context is required"); }
 private static void validateLimit(int limit) { if(limit<1||limit>200) throw new IllegalArgumentException("limit must be between 1 and 200"); }
}