package tech.kayys.numou.history.chronology.domain;
import java.util.Objects;
import java.util.Optional;
/** Inclusive interval with optional endpoints; absent start/end means unbounded past/future. */
public record HistoricalDateInterval(Optional<HistoricalDate> fromInclusive, Optional<HistoricalDate> throughInclusive) {
 public HistoricalDateInterval {
  fromInclusive=Objects.requireNonNull(fromInclusive,"Start endpoint container is required");
  throughInclusive=Objects.requireNonNull(throughInclusive,"End endpoint container is required");
  if(fromInclusive.isEmpty()&&throughInclusive.isEmpty()) throw new IllegalArgumentException("An interval must have at least one bounded endpoint");
  if(fromInclusive.isPresent()&&throughInclusive.isPresent()){
   HistoricalDate from=fromInclusive.orElseThrow(), through=throughInclusive.orElseThrow();
   if(!from.calendarSystem().equals(through.calendarSystem())) throw new IllegalArgumentException("Interval endpoints must use the same calendar system");
   if(from.compareNominallyTo(through)>0) throw new IllegalArgumentException("Interval start must not be after its end");
  }
 }
 public static HistoricalDateInterval from(HistoricalDate start){return new HistoricalDateInterval(Optional.of(Objects.requireNonNull(start)),Optional.empty());}
 public static HistoricalDateInterval through(HistoricalDate end){return new HistoricalDateInterval(Optional.empty(),Optional.of(Objects.requireNonNull(end)));}
 public static HistoricalDateInterval between(HistoricalDate start,HistoricalDate end){return new HistoricalDateInterval(Optional.of(Objects.requireNonNull(start)),Optional.of(Objects.requireNonNull(end)));}
 public CalendarSystemId calendarSystem(){return fromInclusive.or(()->throughInclusive).orElseThrow().calendarSystem();}
 public boolean isUnboundedIntoPast(){return fromInclusive.isEmpty();}
 public boolean isUnboundedIntoFuture(){return throughInclusive.isEmpty();}
}