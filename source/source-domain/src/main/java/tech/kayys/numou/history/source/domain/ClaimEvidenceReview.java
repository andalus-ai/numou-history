package tech.kayys.numou.history.source.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Immutable editorial decision against one evidence item and one claim revision. */
public record ClaimEvidenceReview(UUID id, UUID evidenceId, long claimRevision,
        EvidenceReviewDecision decision, String rationale, String reviewerRef, Instant reviewedAt) {
    public ClaimEvidenceReview {
        Objects.requireNonNull(id, "review id");
        Objects.requireNonNull(evidenceId, "evidence id");
        if (claimRevision < 1) throw new IllegalArgumentException("claim revision must be positive");
        Objects.requireNonNull(decision, "decision");
        rationale = required(rationale, "rationale", 8000);
        reviewerRef = required(reviewerRef, "reviewerRef", 256);
        Objects.requireNonNull(reviewedAt, "reviewedAt");
    }

    public static ClaimEvidenceReview create(UUID evidenceId, long claimRevision,
            EvidenceReviewDecision decision, String rationale, String reviewerRef, Instant now) {
        return new ClaimEvidenceReview(UUID.randomUUID(), evidenceId, claimRevision,
                decision, rationale, reviewerRef, now);
    }

    private static String required(String value, String field, int max) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
        String normalized = value.trim();
        if (normalized.length() > max) throw new IllegalArgumentException(field + " exceeds " + max + " characters");
        return normalized;
    }
}
