-- M21: align PostgreSQL indexes with the bounded historical query hot paths.
-- A claim's revision sequence is monotonic, so the newest visible revision at a snapshot
-- is the greatest record_sequence not exceeding the tenant's captured watermark.
CREATE INDEX historical_claim_revision_snapshot_lookup_idx
    ON historical_claim_revision (tenant_id, claim_id, record_sequence DESC);

-- Subject filters are applied to the claim identity table before/alongside revision lookup.
CREATE INDEX historical_claim_subject_lookup_idx
    ON historical_claim (tenant_id, subject_kind, subject_id, claim_id);

-- Evidence hydration is tenant + claim scoped and deterministically ordered.
-- The equivalent index was created in V1; keep that existing index rather than duplicating it.
-- Review lookup already has a tenant/evidence/revision/sequence index from V11.
