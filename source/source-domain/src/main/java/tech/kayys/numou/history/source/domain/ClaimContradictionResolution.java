package tech.kayys.numou.history.source.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Append-only editorial decision for a CONTRADICTS relation. */
public record ClaimContradictionResolution(
        UUID relationId, long sequence, ClaimContradictionDecision decision,
        String rationale, String actorRef, Instant recordedAt) {
    public ClaimContradictionResolution {
        Objects.requireNonNull(relationId, "relationId");
        if(sequence<1) throw new IllegalArgumentException("sequence must be positive");
        Objects.requireNonNull(decision, "decision");
        rationale=required(rationale,"rationale",4000);
        actorRef=required(actorRef,"actorRef",256);
        Objects.requireNonNull(recordedAt,"recordedAt");
    }
    private static String required(String v,String n,int max) {
        if(v==null||v.isBlank()) throw new IllegalArgumentException(n+" is required");
        String x=v.trim(); if(x.length()>max) throw new IllegalArgumentException(n+" exceeds "+max+" characters"); return x;
    }
}
