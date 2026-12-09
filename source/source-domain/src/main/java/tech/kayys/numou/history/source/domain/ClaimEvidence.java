package tech.kayys.numou.history.source.domain;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** One explicit source-to-claim link; repeated or contradictory evidence is preserved, not collapsed. */
public record ClaimEvidence(UUID id, HistoricalClaimId claimId, HistoricalSourceId sourceId,
 long sourceRevision, EvidenceRelation relation, EvidenceLocatorType locatorType, String locator, String excerpt, Instant recordedAt) {
 public ClaimEvidence {
  Objects.requireNonNull(id,"evidence id"); Objects.requireNonNull(claimId,"claim id");
  Objects.requireNonNull(sourceId,"source id"); if(sourceRevision<1) throw new IllegalArgumentException("source revision must be positive"); Objects.requireNonNull(relation,"relation");
  Objects.requireNonNull(locatorType,"locator type"); locator=validateLocator(locatorType,locator);
  excerpt=optional(excerpt,8000); Objects.requireNonNull(recordedAt,"recordedAt");
 }
 public static ClaimEvidence create(HistoricalClaimId claimId,HistoricalSourceId sourceId,long sourceRevision,
   EvidenceRelation relation,EvidenceLocatorType locatorType,String locator,String excerpt,Instant now) {
  return new ClaimEvidence(UUID.randomUUID(),claimId,sourceId,sourceRevision,relation,locatorType,locator,excerpt,now);
 }
 /** Compatibility factory for callers explicitly referring to the initial source revision. */
 @Deprecated(forRemoval=false)
 public static ClaimEvidence create(HistoricalClaimId claimId,HistoricalSourceId sourceId,EvidenceRelation relation,
   EvidenceLocatorType locatorType,String locator,String excerpt,Instant now) {
  return create(claimId,sourceId,1,relation,locatorType,locator,excerpt,now);
 }
 private static String validateLocator(EvidenceLocatorType type,String value) {
  String normalized=required(value,"locator",1000);
  if(normalized.chars().anyMatch(Character::isISOControl))
   throw new IllegalArgumentException("locator must not contain control characters");
  if(type==EvidenceLocatorType.TIMECODE) {
   if(!normalized.matches("(?:[0-9]{1,2}:)?[0-9]{1,2}:[0-9]{2}(?:\\.[0-9]{1,3})?"))
    throw new IllegalArgumentException("timecode must use MM:SS, HH:MM:SS, or a millisecond fraction");
   String whole=normalized.split("\\\\.",2)[0];
   String[] fields=whole.split(":");
   int seconds=Integer.parseInt(fields[fields.length-1]);
   int minutes=Integer.parseInt(fields[fields.length-2]);
   if(seconds>59 || (fields.length==3 && minutes>59))
    throw new IllegalArgumentException("timecode minute and second fields must be below 60");
  }
  if(type==EvidenceLocatorType.COORDINATE) {
   if(!normalized.matches("-?[0-9]{1,2}(?:\\.[0-9]+)?\\s*,\\s*-?[0-9]{1,3}(?:\\.[0-9]+)?"))
    throw new IllegalArgumentException("coordinate must use decimal latitude,longitude");
   String[] parts=normalized.split(",");
   double latitude=Double.parseDouble(parts[0].trim()), longitude=Double.parseDouble(parts[1].trim());
   if(latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180)
    throw new IllegalArgumentException("coordinate is outside latitude/longitude bounds");
  }
  return normalized;
 }
 private static String required(String v,String f,int max){if(v==null||v.isBlank())throw new IllegalArgumentException(f+" is required");String s=v.trim();if(s.length()>max)throw new IllegalArgumentException(f+" too long");return s;}
 private static String optional(String v,int max){if(v==null||v.isBlank())return null;String s=v.trim();if(s.length()>max)throw new IllegalArgumentException("excerpt too long");return s;}
}