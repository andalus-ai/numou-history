package tech.kayys.numou.history.source.domain;

import tech.kayys.numou.history.chronology.domain.HistoricalDateRange;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Typed semantic assertion attached to one immutable editorial claim revision.
 * The narrative statement remains authoritative for display and source quotation;
 * this structure enables reliable filtering and temporal queries.
 */
public record HistoricalClaimAssertion(
        HistoricalClaimId claimId,
        long claimRevision,
        String subjectKind,
        String subjectId,
        String predicateCode,
        HistoricalClaimObjectKind objectKind,
        String objectReference,
        String objectValue,
        HistoricalDateRange validDuring) {

    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_.:-]{1,79}");

    public HistoricalClaimAssertion {
        Objects.requireNonNull(claimId, "claimId");
        if (claimRevision < 1) throw new IllegalArgumentException("claimRevision must be positive");
        subjectKind = required(subjectKind, "subjectKind", 80);
        subjectId = required(subjectId, "subjectId", 200);
        predicateCode = required(predicateCode, "predicateCode", 80);
        if (!CODE.matcher(predicateCode).matches()) {
            throw new IllegalArgumentException("predicateCode must be a stable uppercase code");
        }
        Objects.requireNonNull(objectKind, "objectKind");
        objectReference = optional(objectReference, "objectReference", 512);
        objectValue = optional(objectValue, "objectValue", 4000);
        if (objectKind == HistoricalClaimObjectKind.ENTITY_REFERENCE) {
            if (objectReference == null || objectValue != null) {
                throw new IllegalArgumentException("ENTITY_REFERENCE requires only objectReference");
            }
        } else if (objectValue == null || objectReference != null) {
            throw new IllegalArgumentException("LITERAL requires only objectValue");
        }
    }

    private static String required(String value, String field, int max) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
        String normalized = value.trim();
        if (normalized.length() > max) throw new IllegalArgumentException(field + " exceeds " + max + " characters");
        return normalized;
    }

    private static String optional(String value, String field, int max) {
        if (value == null) return null;
        String normalized = value.trim();
        if (normalized.isEmpty()) return null;
        if (normalized.length() > max) throw new IllegalArgumentException(field + " exceeds " + max + " characters");
        return normalized;
    }
}
