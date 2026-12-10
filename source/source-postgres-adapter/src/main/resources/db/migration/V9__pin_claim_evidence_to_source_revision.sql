-- Pin every evidence item to the exact immutable source revision it cites.
-- Existing rows are anchored to the source's current revision at migration time.
ALTER TABLE historical_claim_evidence
 ADD COLUMN source_revision bigint;

UPDATE historical_claim_evidence e
   SET source_revision = s.current_revision
  FROM historical_source s
 WHERE s.tenant_id = e.tenant_id
   AND s.source_id = e.source_id;

ALTER TABLE historical_claim_evidence
 ALTER COLUMN source_revision SET NOT NULL,
 ADD CONSTRAINT historical_claim_evidence_source_revision_positive
   CHECK (source_revision > 0),
 ADD CONSTRAINT historical_claim_evidence_source_revision_fk
   FOREIGN KEY (tenant_id, source_id, source_revision)
   REFERENCES historical_source_revision (tenant_id, source_id, revision);

CREATE INDEX historical_claim_evidence_source_revision_idx
 ON historical_claim_evidence (tenant_id, source_id, source_revision, recorded_at, evidence_id);
