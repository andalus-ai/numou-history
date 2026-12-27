package tech.kayys.numou.history.chronology.domain;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
/** Resolves and compares open-ended intervals using registered calendar adapters. */
public final class HistoricalIntervalChronology{
 private final HistoricalChronology chronology;
 public HistoricalIntervalChronology(HistoricalChronology chronology){this.chronology=Objects.requireNonNull(chronology,"Historical chronology is required");}
 public Optional<AbsoluteDayInterval> bounds(HistoricalDateInterval interval){
  Objects.requireNonNull(interval,"Historical interval is required");
  OptionalLong first=OptionalLong.empty(),last=OptionalLong.empty();
  if(interval.fromInclusive().isPresent()){
   Optional<AbsoluteDayRange> start=chronology.bounds(interval.fromInclusive().orElseThrow()); if(start.isEmpty())return Optional.empty();
   first=OptionalLong.of(start.orElseThrow().firstDay());
  }
  if(interval.throughInclusive().isPresent()){
   Optional<AbsoluteDayRange> end=chronology.bounds(interval.throughInclusive().orElseThrow()); if(end.isEmpty())return Optional.empty();
   last=OptionalLong.of(end.orElseThrow().lastDay());
  }
  if(first.isPresent()&&last.isPresent()&&first.getAsLong()>last.getAsLong())throw new IllegalArgumentException("Historical interval resolves to an inverted absolute-day interval");
  return Optional.of(new AbsoluteDayInterval(first,last));
 }
 public Optional<TemporalRelation> compare(HistoricalDateInterval left,HistoricalDateInterval right){
  Objects.requireNonNull(left,"Left interval is required");Objects.requireNonNull(right,"Right interval is required");
  Optional<AbsoluteDayInterval>a=bounds(left),b=bounds(right);if(a.isEmpty()||b.isEmpty())return Optional.empty();
  return Optional.of(a.orElseThrow().relationTo(b.orElseThrow()));
 }
 /** Whether every possible day in inner is contained by outer. */
 public Optional<Boolean> contains(HistoricalDateInterval outer,HistoricalDateInterval inner){
  Objects.requireNonNull(outer,"Outer interval is required");Objects.requireNonNull(inner,"Inner interval is required");
  Optional<AbsoluteDayInterval>a=bounds(outer),b=bounds(inner);if(a.isEmpty()||b.isEmpty())return Optional.empty();
  return Optional.of(a.orElseThrow().contains(b.orElseThrow()));
 }
}