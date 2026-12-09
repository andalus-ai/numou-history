package tech.kayys.numou.history.source.domain;

import java.time.Instant;
import java.util.Objects;

/** Immutable editorial revision. The current state is a projection over this append-only history. */
public record HistoricalClaimRevision(
        HistoricalClaimId claimId,
        long revision,
        String statement,
        HistoricalClaimStatus status,
        String changeReason,
        String actorRef,
        Instant recordedAt,
        HistoricalClaimId supersededByClaimId) {

    public HistoricalClaimRevision {
        Objects.requireNonNull(claimId, "claimId");
        if (revision < 1) throw new IllegalArgumentException("revision must be positive");
        statement = required(statement, "statement", 8000);
        Objects.requireNonNull(status, "status");
        changeReason = required(changeReason, "changeReason", 2000);
        actorRef = required(actorRef, "actorRef", 256);
        Objects.requireNonNull(recordedAt, "recordedAt");
        if ((status == HistoricalClaimStatus.SUPERSEDED) != (supersededByClaimId != null))
            throw new IllegalArgumentException("only superseded claims must reference a replacement claim");
        if (claimId.equals(supersededByClaimId))
            throw new IllegalArgumentException("a claim cannot supersede itself");
    }

    public static HistoricalClaimRevision initial(HistoricalClaim claim, String actorRef) {
        return new HistoricalClaimRevision(claim.id(), claim.revision(), claim.statement(),
                HistoricalClaimStatus.DRAFT, "Claim created", actorRef, claim.createdAt(), null);
    }

    public HistoricalClaimRevision next(String nextStatement, HistoricalClaimStatus nextStatus,
            String reason, String actor, Instant now, HistoricalClaimId replacement) {
        Objects.requireNonNull(nextStatus, "nextStatus");
        if (status == HistoricalClaimStatus.SUPERSEDED)
            throw new IllegalStateException("superseded claims are terminal");
        if (now.isBefore(recordedAt)) throw new IllegalArgumentException("revision time cannot move backwards");
        if (nextStatus == HistoricalClaimStatus.SUPERSEDED) {
            if (replacement == null) throw new IllegalArgumentException("replacement claim is required");
        } else if (replacement != null) {
            throw new IllegalArgumentException("replacement is only valid when superseding a claim");
        }
        boolean allowed = switch (status) {
            case DRAFT -> nextStatus == HistoricalClaimStatus.DRAFT
                    || nextStatus == HistoricalClaimStatus.IN_REVIEW
                    || nextStatus == HistoricalClaimStatus.SUPERSEDED;
            case IN_REVIEW -> nextStatus == HistoricalClaimStatus.ACCEPTED
                    || nextStatus == HistoricalClaimStatus.REJECTED
                    || nextStatus == HistoricalClaimStatus.DRAFT
                    || nextStatus == HistoricalClaimStatus.SUPERSEDED;
            case ACCEPTED -> nextStatus == HistoricalClaimStatus.SUPERSEDED;
            case REJECTED -> nextStatus == HistoricalClaimStatus.REJECTED
                    || nextStatus == HistoricalClaimStatus.DRAFT
                    || nextStatus == HistoricalClaimStatus.IN_REVIEW
                    || nextStatus == HistoricalClaimStatus.SUPERSEDED;
            case SUPERSEDED -> false;
        };
        if (!allowed) throw new IllegalStateException("invalid claim transition: " + status + " -> " + nextStatus);
        return new HistoricalClaimRevision(claimId, Math.addExact(revision, 1),
                nextStatement == null ? statement : nextStatement, nextStatus, reason, actor, now, replacement);
    }

    private static String required(String value, String field, int max) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
        String normalized = value.trim();
        if (normalized.length() > max) throw new IllegalArgumentException(field + " exceeds " + max + " characters");
        return normalized;
    }
}
