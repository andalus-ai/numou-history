-- M7: append-only claim revision history with a mutable, tenant-scoped current-state pointer.
CREATE TABLE historical_claim_revision (
    tenant_id uuid NOT NULL,
    claim_id uuid NOT NULL,
    revision bigint NOT NULL CHECK (revision > 0),
    statement varchar(8000) NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('DRAFT','IN_REVIEW','ACCEPTED','REJECTED','SUPERSEDED')),
    change_reason varchar(2000) NOT NULL,
    actor_ref varchar(256) NOT NULL,
    recorded_at timestamptz NOT NULL,
    superseded_by_claim_id uuid,
    PRIMARY KEY (tenant_id, claim_id, revision),
    FOREIGN KEY (tenant_id, claim_id) REFERENCES historical_claim(tenant_id, claim_id),
    FOREIGN KEY (tenant_id, superseded_by_claim_id) REFERENCES historical_claim(tenant_id, claim_id),
    CHECK ((status = 'SUPERSEDED') = (superseded_by_claim_id IS NOT NULL)),
    CHECK (superseded_by_claim_id IS NULL OR superseded_by_claim_id <> claim_id)
);

CREATE TABLE historical_claim_lifecycle_head (
    tenant_id uuid NOT NULL,
    claim_id uuid NOT NULL,
    current_revision bigint NOT NULL CHECK (current_revision > 0),
    current_status varchar(16) NOT NULL CHECK (current_status IN ('DRAFT','IN_REVIEW','ACCEPTED','REJECTED','SUPERSEDED')),
    superseded_by_claim_id uuid,
    updated_at timestamptz NOT NULL,
    PRIMARY KEY (tenant_id, claim_id),
    FOREIGN KEY (tenant_id, claim_id, current_revision)
        REFERENCES historical_claim_revision(tenant_id, claim_id, revision)
        DEFERRABLE INITIALLY DEFERRED,
    FOREIGN KEY (tenant_id, superseded_by_claim_id)
        REFERENCES historical_claim(tenant_id, claim_id),
    CHECK ((current_status = 'SUPERSEDED') = (superseded_by_claim_id IS NOT NULL)),
    CHECK (superseded_by_claim_id IS NULL OR superseded_by_claim_id <> claim_id)
);

-- Backfill existing claims before installing the insert trigger.
INSERT INTO historical_claim_revision
    (tenant_id, claim_id, revision, statement, status, change_reason, actor_ref, recorded_at)
SELECT tenant_id, claim_id, revision, statement, 'DRAFT', 'Claim lifecycle initialized',
       'system:migration', created_at
FROM historical_claim
ON CONFLICT (tenant_id, claim_id, revision) DO NOTHING;

INSERT INTO historical_claim_lifecycle_head
    (tenant_id, claim_id, current_revision, current_status, updated_at)
SELECT tenant_id, claim_id, revision, 'DRAFT', created_at
FROM historical_claim
ON CONFLICT (tenant_id, claim_id) DO NOTHING;

CREATE FUNCTION numou_history_initialize_claim_lifecycle()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO historical_claim_revision
        (tenant_id, claim_id, revision, statement, status, change_reason, actor_ref, recorded_at)
    VALUES (NEW.tenant_id, NEW.claim_id, NEW.revision, NEW.statement, 'DRAFT',
            'Claim created', 'system:claim-registration', NEW.created_at);
    INSERT INTO historical_claim_lifecycle_head
        (tenant_id, claim_id, current_revision, current_status, updated_at)
    VALUES (NEW.tenant_id, NEW.claim_id, NEW.revision, 'DRAFT', NEW.created_at);
    RETURN NEW;
END;
$$;

CREATE TRIGGER historical_claim_initialize_lifecycle
    AFTER INSERT ON historical_claim
    FOR EACH ROW EXECUTE FUNCTION numou_history_initialize_claim_lifecycle();

CREATE FUNCTION numou_history_reject_claim_revision_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'historical claim revisions are append-only';
END;
$$;
CREATE TRIGGER historical_claim_revision_append_only
    BEFORE UPDATE OR DELETE ON historical_claim_revision
    FOR EACH ROW EXECUTE FUNCTION numou_history_reject_claim_revision_mutation();
CREATE TRIGGER historical_claim_revision_no_truncate
    BEFORE TRUNCATE ON historical_claim_revision
    FOR EACH STATEMENT EXECUTE FUNCTION numou_history_reject_claim_revision_mutation();

CREATE INDEX historical_claim_revision_history_idx
    ON historical_claim_revision (tenant_id, claim_id, revision DESC);
CREATE INDEX historical_claim_lifecycle_status_idx
    ON historical_claim_lifecycle_head (tenant_id, current_status, updated_at DESC);

ALTER TABLE historical_claim_revision ENABLE ROW LEVEL SECURITY;
ALTER TABLE historical_claim_revision FORCE ROW LEVEL SECURITY;
CREATE POLICY historical_claim_revision_tenant_policy ON historical_claim_revision
    USING (tenant_id = NULLIF(current_setting('numou.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('numou.tenant_id', true), '')::uuid);

ALTER TABLE historical_claim_lifecycle_head ENABLE ROW LEVEL SECURITY;
ALTER TABLE historical_claim_lifecycle_head FORCE ROW LEVEL SECURITY;
CREATE POLICY historical_claim_lifecycle_head_tenant_policy ON historical_claim_lifecycle_head
    USING (tenant_id = NULLIF(current_setting('numou.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('numou.tenant_id', true), '')::uuid);
