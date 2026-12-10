-- M9: immutable editorial reviews bound to both an evidence item and claim revision.
CREATE TABLE historical_claim_evidence_review (
    tenant_id uuid NOT NULL,
    review_id uuid NOT NULL,
    evidence_id uuid NOT NULL,
    claim_revision bigint NOT NULL CHECK (claim_revision > 0),
    decision varchar(24) NOT NULL CHECK (decision IN ('ACCEPT','REQUEST_CHANGES','REJECT')),
    rationale varchar(8000) NOT NULL,
    reviewer_ref varchar(256) NOT NULL,
    reviewed_at timestamptz NOT NULL,
    PRIMARY KEY (tenant_id, review_id),
    FOREIGN KEY (tenant_id, evidence_id)
        REFERENCES historical_claim_evidence (tenant_id, evidence_id)
);
ALTER TABLE historical_claim_evidence ADD CONSTRAINT historical_claim_evidence_identity_uq\n    UNIQUE (tenant_id, evidence_id, claim_id);\n\nCREATE INDEX historical_claim_evidence_review_history_idx
    ON historical_claim_evidence_review (tenant_id, evidence_id, reviewed_at, review_id);
CREATE INDEX historical_claim_evidence_review_acceptance_idx
    ON historical_claim_evidence_review (tenant_id, evidence_id, claim_revision, decision);

CREATE TRIGGER historical_claim_evidence_review_append_only
    BEFORE UPDATE OR DELETE ON historical_claim_evidence_review
    FOR EACH ROW EXECUTE FUNCTION numou_history_reject_immutable_mutation();

ALTER TABLE historical_claim_evidence_review ENABLE ROW LEVEL SECURITY;
ALTER TABLE historical_claim_evidence_review FORCE ROW LEVEL SECURITY;
CREATE POLICY historical_claim_evidence_review_tenant_policy ON historical_claim_evidence_review
    USING (tenant_id = NULLIF(current_setting('numou.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('numou.tenant_id', true), '')::uuid);
