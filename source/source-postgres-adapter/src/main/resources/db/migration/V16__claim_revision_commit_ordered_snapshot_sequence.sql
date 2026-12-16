-- M19: a per-tenant commit-ordered watermark for reproducible multi-page query snapshots.
-- A transaction-scoped tenant advisory lock is held until commit. Sequence allocation happens
-- only after acquiring that lock, so a later writer for the same tenant cannot commit first.
CREATE SEQUENCE historical_claim_revision_record_sequence_seq;

ALTER TABLE historical_claim_revision ADD COLUMN record_sequence bigint;

WITH ordered AS (
    SELECT tenant_id, claim_id, revision,
           row_number() OVER (ORDER BY recorded_at, tenant_id, claim_id, revision) AS ordinal
      FROM historical_claim_revision
)
UPDATE historical_claim_revision r
   SET record_sequence = nextval('historical_claim_revision_record_sequence_seq')
  FROM ordered o
 WHERE r.tenant_id=o.tenant_id AND r.claim_id=o.claim_id AND r.revision=o.revision;

ALTER TABLE historical_claim_revision
    ALTER COLUMN record_sequence SET NOT NULL,
    ADD CONSTRAINT historical_claim_revision_record_sequence_positive CHECK (record_sequence > 0);

CREATE UNIQUE INDEX historical_claim_revision_record_sequence_idx
    ON historical_claim_revision (tenant_id, record_sequence);

CREATE FUNCTION numou_history_assign_claim_record_sequence()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, public AS $
BEGIN
    PERFORM pg_advisory_xact_lock(hashtextextended(NEW.tenant_id::text, 741903));
    NEW.record_sequence := nextval('historical_claim_revision_record_sequence_seq');
    RETURN NEW;
END;
$$;

CREATE TRIGGER historical_claim_revision_record_sequence
    BEFORE INSERT ON historical_claim_revision
    FOR EACH ROW EXECUTE FUNCTION numou_history_assign_claim_record_sequence();
