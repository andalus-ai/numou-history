package tech.kayys.numou.history.chronology.domain;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Calendar adapter for a jurisdiction-specific Julian-to-Gregorian reform.
 * It rejects civil labels omitted by the reform and maps each side using the
 * appropriate proleptic calendar arithmetic.
 */
public final class ReformedCalendarDateConverter implements CalendarDateConverter {
    private final CalendarReformPolicy policy;
    private final long lastJulianAbsoluteDay;
    private final GregorianCalendarDateConverter gregorian = new GregorianCalendarDateConverter();
    private final JulianCalendarDateConverter julian = new JulianCalendarDateConverter();

    public ReformedCalendarDateConverter(CalendarReformPolicy policy) {
        this.policy = Objects.requireNonNull(policy, "Calendar reform policy is required");
        HistoricalDate last = policy.lastJulianDate();
        this.lastJulianAbsoluteDay = JulianCalendarDateConverter.toDayNumber(
                last.astronomicalYear(), last.month(), last.day());
    }

    public CalendarReformPolicy policy() {
        return policy;
    }

    @Override
    public CalendarSystemId calendarSystem() {
        return policy.calendarSystem();
    }

    @Override
    public OptionalLong toAbsoluteDay(HistoricalDate date) {
        Objects.requireNonNull(date, "Date is required");
        requireCalendar(date);
        if (date.precision() != DatePrecision.DAY) return OptionalLong.empty();
        return OptionalLong.of(convertLabel(date));
    }

    @Override
    public HistoricalDate fromAbsoluteDay(long absoluteDay) {
        HistoricalDate converted = absoluteDay <= lastJulianAbsoluteDay
                ? julian.fromAbsoluteDay(absoluteDay)
                : gregorian.fromAbsoluteDay(absoluteDay);
        return rebind(converted);
    }

    @Override
    public Optional<AbsoluteDayRange> toAbsoluteDayBounds(HistoricalDate date) {
        Objects.requireNonNull(date, "Date is required");
        requireCalendar(date);
        int firstMonth = date.precision() == DatePrecision.YEAR ? 1 : date.month();
        int lastMonth = date.precision() == DatePrecision.YEAR ? 12 : date.month();
        int firstDay = date.precision() == DatePrecision.DAY ? date.day() : 1;
        int lastDay = date.precision() == DatePrecision.DAY ? date.day()
                : daysInMonth(date.astronomicalYear(), lastMonth, lastMonth, date.astronomicalYear());

        long first = convertLabel(HistoricalDate.day(
                date.astronomicalYear(), firstMonth, firstDay, JulianCalendarDateConverter.ID));
        long last = convertLabel(HistoricalDate.day(
                date.astronomicalYear(), lastMonth, lastDay, GregorianCalendarDateConverter.ID));
        if (first > last) {
            throw new IllegalArgumentException("Historical date precision resolves to an inverted reform interval");
        }
        return Optional.of(new AbsoluteDayRange(first, last));
    }

    private long convertLabel(HistoricalDate date) {
        long year = date.astronomicalYear();
        int month = date.month();
        int day = date.day();
        HistoricalDate lastJulian = policy.lastJulianDate();
        HistoricalDate firstGregorian = policy.firstGregorianDate();
        HistoricalDate label = HistoricalDate.day(year, month, day,
                JulianCalendarDateConverter.ID);

        if (CalendarReformPolicy.compareLabels(label, lastJulian) <= 0) {
            return JulianCalendarDateConverter.toDayNumber(year, month, day);
        }
        if (CalendarReformPolicy.compareLabels(label, firstGregorian) >= 0) {
            return GregorianCalendarDateConverter.toDayNumber(year, month, day);
        }
        throw new IllegalArgumentException("Date label was skipped by the " + policy.jurisdiction()
                + " calendar reform: " + year + "-" + month + "-" + day);
    }

    private int daysInMonth(long year, int month, int ignoredMonth, long ignoredYear) {
        HistoricalDate finalLabel = HistoricalDate.day(year, month, 1, JulianCalendarDateConverter.ID);
        boolean julianSide = CalendarReformPolicy.compareLabels(finalLabel, policy.lastJulianDate()) <= 0;
        return julianSide
                ? JulianCalendarDateConverter.daysInMonth(year, month)
                : GregorianCalendarDateConverter.daysInMonth(year, month);
    }

    private HistoricalDate rebind(HistoricalDate date) {
        return new HistoricalDate(date.astronomicalYear(), date.month(), date.day(),
                DatePrecision.DAY, calendarSystem(), false, "");
    }

    private void requireCalendar(HistoricalDate date) {
        if (!calendarSystem().equals(date.calendarSystem())) {
            throw new IllegalArgumentException("Expected " + calendarSystem().value()
                    + " date but received " + date.calendarSystem().value());
        }
    }
}
