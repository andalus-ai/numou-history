-- M15: allow the existing durable rebuild lifecycle to replay distinct canonical outbox streams.
ALTER TABLE historical_relationship_projection_rebuild_run
    ADD COLUMN source_kind varchar(24) NOT NULL DEFAULT 'RELATIONSHIP'
    CHECK (source_kind IN ('RELATIONSHIP','CLAIM'));
CREATE INDEX historical_projection_rebuild_source_scope_idx
    ON historical_relationship_projection_rebuild_run(source_kind, tenant_id, status);
