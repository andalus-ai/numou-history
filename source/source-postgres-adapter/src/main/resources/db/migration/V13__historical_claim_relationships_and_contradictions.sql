-- M13: immutable relationships between exact claim revisions and append-only contradiction decisions.
CREATE TABLE historical_claim_relation (
    tenant_id uuid NOT NULL,
    relation_id uuid NOT NULL,
    from_claim_id uuid NOT NULL,
    from_revision bigint NOT NULL CHECK (from_revision > 0),
    to_claim_id uuid NOT NULL,
    to_revision bigint NOT NULL CHECK (to_revision > 0),
    relation_type varchar(24) NOT NULL CHECK (relation_type IN ('SUPPORTS','CONTRADICTS','QUALIFIES','DERIVES_FROM')),
    rationale varchar(2000) NOT NULL CHECK (btrim(rationale) <> ''),
    actor_ref varchar(256) NOT NULL CHECK (btrim(actor_ref) <> ''),
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (tenant_id, relation_id),
    CHECK (from_claim_id <> to_claim_id OR from_revision <> to_revision),
    FOREIGN KEY (tenant_id, from_claim_id, from_revision)
        REFERENCES historical_claim_revision(tenant_id, claim_id, revision),
    FOREIGN KEY (tenant_id, to_claim_id, to_revision)
        REFERENCES historical_claim_revision(tenant_id, claim_id, revision)
);
CREATE UNIQUE INDEX historical_claim_relation_unique_edge_idx
    ON historical_claim_relation(tenant_id, from_claim_id, from_revision, to_claim_id, to_revision, relation_type);
CREATE UNIQUE INDEX historical_claim_relation_contradiction_pair_idx
    ON historical_claim_relation(tenant_id, LEAST(from_claim_id, to_claim_id),
        CASE WHEN from_claim_id < to_claim_id THEN from_revision ELSE to_revision END,
        GREATEST(from_claim_id, to_claim_id),
        CASE WHEN from_claim_id < to_claim_id THEN to_revision ELSE from_revision END)
    WHERE relation_type = 'CONTRADICTS';
CREATE INDEX historical_claim_relation_incoming_idx
    ON historical_claim_relation(tenant_id, to_claim_id, to_revision, recorded_at);
CREATE INDEX historical_claim_relation_outgoing_idx
    ON historical_claim_relation(tenant_id, from_claim_id, from_revision, recorded_at);

CREATE TABLE historical_claim_contradiction_resolution (
    tenant_id uuid NOT NULL,
    relation_id uuid NOT NULL,
    sequence bigint NOT NULL CHECK (sequence > 0),
    decision varchar(32) NOT NULL CHECK (decision IN
        ('ACCEPT_FROM_CLAIM','ACCEPT_TO_CLAIM','BOTH_REMAIN_PLAUSIBLE','UNRESOLVED','WITHDRAW_RELATION')),
    rationale varchar(4000) NOT NULL CHECK (btrim(rationale) <> ''),
    actor_ref varchar(256) NOT NULL CHECK (btrim(actor_ref) <> ''),
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (tenant_id, relation_id, sequence),
    FOREIGN KEY (tenant_id, relation_id)
        REFERENCES historical_claim_relation(tenant_id, relation_id)
);
CREATE INDEX historical_claim_contradiction_latest_idx
    ON historical_claim_contradiction_resolution(tenant_id, relation_id, sequence DESC);

CREATE FUNCTION numou_history_reject_claim_relation_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'historical claim relationships and decisions are append-only'; END;
$$;
CREATE TRIGGER historical_claim_relation_append_only
    BEFORE UPDATE OR DELETE ON historical_claim_relation
    FOR EACH ROW EXECUTE FUNCTION numou_history_reject_claim_relation_mutation();
CREATE TRIGGER historical_claim_relation_no_truncate
    BEFORE TRUNCATE ON historical_claim_relation
    FOR EACH STATEMENT EXECUTE FUNCTION numou_history_reject_claim_relation_mutation();
CREATE TRIGGER historical_claim_contradiction_resolution_append_only
    BEFORE UPDATE OR DELETE ON historical_claim_contradiction_resolution
    FOR EACH ROW EXECUTE FUNCTION numou_history_reject_claim_relation_mutation();
CREATE TRIGGER historical_claim_contradiction_resolution_no_truncate
    BEFORE TRUNCATE ON historical_claim_contradiction_resolution
    FOR EACH STATEMENT EXECUTE FUNCTION numou_history_reject_claim_relation_mutation();

ALTER TABLE historical_claim_relation ENABLE ROW LEVEL SECURITY;
ALTER TABLE historical_claim_relation FORCE ROW LEVEL SECURITY;
CREATE POLICY historical_claim_relation_tenant_policy ON historical_claim_relation
    USING (tenant_id = NULLIF(current_setting('numou.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('numou.tenant_id', true), '')::uuid);
ALTER TABLE historical_claim_contradiction_resolution ENABLE ROW LEVEL SECURITY;
ALTER TABLE historical_claim_contradiction_resolution FORCE ROW LEVEL SECURITY;
CREATE POLICY historical_claim_contradiction_resolution_tenant_policy ON historical_claim_contradiction_resolution
    USING (tenant_id = NULLIF(current_setting('numou.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('numou.tenant_id', true), '')::uuid);
