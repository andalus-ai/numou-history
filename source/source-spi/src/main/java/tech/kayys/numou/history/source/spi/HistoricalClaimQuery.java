package tech.kayys.numou.history.source.spi;

import tech.kayys.numou.history.chronology.domain.DatePrecision;
import tech.kayys.numou.history.chronology.domain.HistoricalDate;
import tech.kayys.numou.history.source.domain.HistoricalClaimStatus;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Bounded keyset query. Record-time and historical valid-time filters are independent. */
public record HistoricalClaimQuery(
        String text, String subjectKind, String subjectId, String predicateCode,
        HistoricalClaimStatus status, Instant recordedAtOrBefore, HistoricalDate validAt,
        Cursor after, int limit) {
    public HistoricalClaimQuery {
        text = normalize(text, 500, "text");
        subjectKind = normalize(subjectKind, 80, "subjectKind");
        subjectId = normalize(subjectId, 200, "subjectId");
        predicateCode = normalize(predicateCode, 80, "predicateCode");
        if (predicateCode != null && !predicateCode.matches("[A-Z][A-Z0-9_.:-]{1,79}"))
            throw new IllegalArgumentException("predicateCode must be a stable uppercase code");
        if (validAt != null && validAt.precision() != DatePrecision.DAY)
            throw new IllegalArgumentException("validAt must have day precision; partial dates are not expanded");
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("limit must be between 1 and 100");
    }
    private static String normalize(String value, int max, String field) {
        if (value == null) return null;
        String v = value.trim();
        if (v.isEmpty()) return null;
        if (v.length() > max) throw new IllegalArgumentException(field + " exceeds " + max + " characters");
        return v;
    }
    /**
     * Continuation position plus the immutable per-tenant record-sequence watermark
     * captured by the first page. Reuse the same watermark for every subsequent page.
     */
    public record Cursor(Instant recordedAt, UUID claimId, long snapshotSequence) {
        public Cursor {
            Objects.requireNonNull(recordedAt, "recordedAt");
            Objects.requireNonNull(claimId, "claimId");
            if (snapshotSequence < 1) throw new IllegalArgumentException("snapshotSequence must be positive");
        }
    }
}
