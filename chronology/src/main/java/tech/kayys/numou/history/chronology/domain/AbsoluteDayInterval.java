package tech.kayys.numou.history.chronology.domain;
import java.util.Objects;
import java.util.OptionalLong;
/** Inclusive absolute-day interval; absent lower/upper bound means negative/positive infinity. */
public record AbsoluteDayInterval(OptionalLong firstDay,OptionalLong lastDay){
 public AbsoluteDayInterval{
  Objects.requireNonNull(firstDay,"Lower-bound container is required"); Objects.requireNonNull(lastDay,"Upper-bound container is required");
  if(firstDay.isEmpty()&&lastDay.isEmpty()) throw new IllegalArgumentException("An absolute interval must have at least one finite bound");
  if(firstDay.isPresent()&&lastDay.isPresent()&&firstDay.getAsLong()>lastDay.getAsLong()) throw new IllegalArgumentException("First day must not be after last day");
 }
 public boolean isUnboundedIntoPast(){return firstDay.isEmpty();}
 public boolean isUnboundedIntoFuture(){return lastDay.isEmpty();}
 public boolean contains(AbsoluteDayInterval other){
  Objects.requireNonNull(other,"Other interval is required");
  boolean lower=firstDay.isEmpty()||(other.firstDay.isPresent()&&firstDay.getAsLong()<=other.firstDay.getAsLong());
  boolean upper=lastDay.isEmpty()||(other.lastDay.isPresent()&&lastDay.getAsLong()>=other.lastDay.getAsLong());
  return lower&&upper;
 }
 public TemporalRelation relationTo(AbsoluteDayInterval other){
  Objects.requireNonNull(other,"Other interval is required");
  if(before(this,other))return TemporalRelation.BEFORE;
  if(before(other,this))return TemporalRelation.AFTER;
  if(firstDay.equals(other.firstDay)&&lastDay.equals(other.lastDay))return TemporalRelation.SAME;
  return TemporalRelation.OVERLAPS;
 }
 private static boolean before(AbsoluteDayInterval a,AbsoluteDayInterval b){
  return a.lastDay.isPresent()&&b.firstDay.isPresent()&&a.lastDay.getAsLong()<b.firstDay.getAsLong();
 }
}