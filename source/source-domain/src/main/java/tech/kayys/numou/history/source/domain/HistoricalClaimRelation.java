package tech.kayys.numou.history.source.domain;

import java.util.Objects;
import java.util.UUID;

/** Immutable edge between exact claim revisions; it never changes either claim's status. */
public record HistoricalClaimRelation(
        UUID id,
        HistoricalClaimId fromClaimId,
        long fromRevision,
        HistoricalClaimId toClaimId,
        long toRevision,
        HistoricalClaimRelationType type,
        String rationale,
        String actorRef) {
    public HistoricalClaimRelation {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(fromClaimId, "fromClaimId");
        Objects.requireNonNull(toClaimId, "toClaimId");
        Objects.requireNonNull(type, "type");
        if (fromRevision < 1 || toRevision < 1) throw new IllegalArgumentException("claim revisions must be positive");
        if (fromClaimId.equals(toClaimId) && fromRevision == toRevision)
            throw new IllegalArgumentException("a claim revision cannot relate to itself");
        rationale = required(rationale, "rationale", 2000);
        actorRef = required(actorRef, "actorRef", 256);
    }
    private static String required(String v, String n, int max) {
        if (v == null || v.isBlank()) throw new IllegalArgumentException(n + " is required");
        String x=v.trim(); if(x.length()>max) throw new IllegalArgumentException(n+" exceeds "+max+" characters"); return x;
    }
}
