package tech.kayys.numou.history.chronology.domain;

import java.util.Objects;

/**
 * Explicitly quantified uncertainty for a historical date.
 *
 * <p>The endpoints are inclusive and retain their own precision and calendar.
 * Unlike {@link HistoricalDate#approximate()}, this value supplies actual
 * earliest/latest bounds that can be compared on the chronology axis.</p>
 */
public record HistoricalDateUncertainty(
        HistoricalDate earliestPossible,
        HistoricalDate latestPossible,
        String originalExpression) {

    public HistoricalDateUncertainty {
        Objects.requireNonNull(earliestPossible, "Earliest possible date is required");
        Objects.requireNonNull(latestPossible, "Latest possible date is required");
        if (!earliestPossible.calendarSystem().equals(latestPossible.calendarSystem())) {
            throw new IllegalArgumentException("Uncertainty endpoints must use the same calendar system");
        }
        if (earliestPossible.approximate() || latestPossible.approximate()) {
            throw new IllegalArgumentException("Uncertainty endpoints must be explicit bounds, not unquantified approximations");
        }
        if (earliestPossible.compareNominallyTo(latestPossible) > 0) {
            throw new IllegalArgumentException("Earliest possible date must not be after latest possible date");
        }
        originalExpression = originalExpression == null ? "" : originalExpression.trim();
        if (originalExpression.length() > 1000) {
            throw new IllegalArgumentException("Original date expression cannot exceed 1000 characters");
        }
    }

    public static HistoricalDateUncertainty exact(HistoricalDate date) {
        Objects.requireNonNull(date, "Date is required");
        if (date.approximate()) {
            throw new IllegalArgumentException("An unquantified approximate date cannot be treated as exact");
        }
        return new HistoricalDateUncertainty(date, date, date.originalExpression());
    }

    public boolean isExactNominalDate() {
        return earliestPossible.equals(latestPossible) && !earliestPossible.approximate();
    }
}
