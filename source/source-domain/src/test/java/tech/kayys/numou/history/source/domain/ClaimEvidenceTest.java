package tech.kayys.numou.history.source.domain;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;

class ClaimEvidenceTest {
 private final HistoricalClaimId claimId=HistoricalClaimId.generate();
 private final HistoricalSourceId sourceId=HistoricalSourceId.generate();
 private final Instant now=Instant.parse("2026-12-09T00:00:00Z");

 @Test void evidenceMustPinToPositiveSourceRevision() {
  assertThrows(IllegalArgumentException.class,()->ClaimEvidence.create(claimId,sourceId,0,
   EvidenceRelation.SUPPORTS,EvidenceLocatorType.PAGE,"p. 12",null,now));
 }

 @Test void timecodeLocatorUsesExplicitTimeFormat() {
  assertDoesNotThrow(()->ClaimEvidence.create(claimId,sourceId,1,
   EvidenceRelation.SUPPORTS,EvidenceLocatorType.TIMECODE,"01:02:03.250",null,now));
  assertThrows(IllegalArgumentException.class,()->ClaimEvidence.create(claimId,sourceId,1,
   EvidenceRelation.SUPPORTS,EvidenceLocatorType.TIMECODE,"chapter three",null,now));
  assertThrows(IllegalArgumentException.class,()->ClaimEvidence.create(claimId,sourceId,1,
   EvidenceRelation.SUPPORTS,EvidenceLocatorType.TIMECODE,"01:75",null,now));
 }

 @Test void coordinateLocatorUsesBoundedDecimalLatitudeAndLongitude() {
  assertDoesNotThrow(()->ClaimEvidence.create(claimId,sourceId,1,
   EvidenceRelation.CONTEXTUALIZES,EvidenceLocatorType.COORDINATE,"-6.2088, 106.8456",null,now));
  assertThrows(IllegalArgumentException.class,()->ClaimEvidence.create(claimId,sourceId,1,
   EvidenceRelation.CONTEXTUALIZES,EvidenceLocatorType.COORDINATE,"91, 181",null,now));
  assertThrows(IllegalArgumentException.class,()->ClaimEvidence.create(claimId,sourceId,1,
   EvidenceRelation.CONTEXTUALIZES,EvidenceLocatorType.COORDINATE,"Jakarta",null,now));
 }
}
