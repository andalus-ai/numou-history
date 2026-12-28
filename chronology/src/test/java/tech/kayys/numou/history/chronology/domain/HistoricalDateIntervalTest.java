package tech.kayys.numou.history.chronology.domain;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class HistoricalDateIntervalTest{
 private static final CalendarSystemId G=CalendarSystemId.of("gregorian");
 private final HistoricalIntervalChronology chronology=new HistoricalIntervalChronology(HistoricalChronology.standard());
 @Test void modelsOpenEndpointsWithoutInventingDates(){
  var from=HistoricalDateInterval.from(HistoricalDate.year(1945,G));var through=HistoricalDateInterval.through(HistoricalDate.year(1945,G));
  assertTrue(from.isUnboundedIntoFuture());assertTrue(through.isUnboundedIntoPast());
  assertTrue(chronology.bounds(from).orElseThrow().isUnboundedIntoFuture());assertTrue(chronology.bounds(through).orElseThrow().isUnboundedIntoPast());
 }
 @Test void requiresAtLeastOneEndpoint(){assertThrows(IllegalArgumentException.class,()->new HistoricalDateInterval(java.util.Optional.empty(),java.util.Optional.empty()));}
 @Test void rejectsMixedCalendarsAndReversedEndpoints(){
  assertThrows(IllegalArgumentException.class,()->HistoricalDateInterval.between(HistoricalDate.year(100,G),HistoricalDate.year(101,CalendarSystemId.of("julian"))));
  assertThrows(IllegalArgumentException.class,()->HistoricalDateInterval.between(HistoricalDate.year(101,G),HistoricalDate.year(100,G)));
 }
 @Test void comparesOpenIntervalsWithFiniteIntervals(){
  var ongoing=HistoricalDateInterval.from(HistoricalDate.year(1945,G));var earlier=HistoricalDateInterval.through(HistoricalDate.year(1944,G));
  assertEquals(TemporalRelation.AFTER,chronology.compare(ongoing,earlier).orElseThrow());
  assertEquals(TemporalRelation.BEFORE,chronology.compare(earlier,ongoing).orElseThrow());
 }
 @Test void checksContainmentWithInfiniteBounds(){
  var allFuture=HistoricalDateInterval.from(HistoricalDate.year(1900,G));
  var finite=HistoricalDateInterval.between(HistoricalDate.year(1945,G),HistoricalDate.year(2000,G));
  var startsLater=HistoricalDateInterval.from(HistoricalDate.year(2001,G));
  assertTrue(chronology.contains(allFuture,finite).orElseThrow());assertFalse(chronology.contains(finite,allFuture).orElseThrow());
  assertFalse(chronology.contains(finite,startsLater).orElseThrow());
 }
 @Test void partialPrecisionExpandsWithoutInventingAnEnd(){
  var year=HistoricalDateInterval.from(HistoricalDate.year(2000,G));var bounds=chronology.bounds(year).orElseThrow();
  assertTrue(bounds.firstDay().isPresent());assertTrue(bounds.lastDay().isEmpty());
 }
}