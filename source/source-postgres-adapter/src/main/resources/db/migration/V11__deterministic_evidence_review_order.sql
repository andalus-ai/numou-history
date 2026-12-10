-- Give every editorial review a database-assigned append order.
-- Timestamps are supplied by application clocks and are not a reliable ordering primitive.
ALTER TABLE historical_claim_evidence_review
    ADD COLUMN review_sequence bigint GENERATED ALWAYS AS IDENTITY;

CREATE UNIQUE INDEX historical_claim_evidence_review_sequence_uq
    ON historical_claim_evidence_review (tenant_id, review_sequence);

DROP INDEX IF EXISTS historical_claim_evidence_review_acceptance_idx;
CREATE INDEX historical_claim_evidence_review_acceptance_idx
    ON historical_claim_evidence_review (tenant_id, evidence_id, claim_revision, review_sequence DESC);
