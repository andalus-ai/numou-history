-- M12: typed semantic assertions attached to exact immutable claim revisions.
CREATE TABLE historical_claim_assertion (
    tenant_id uuid NOT NULL,
    assertion_id uuid NOT NULL,
    claim_id uuid NOT NULL,
    claim_revision bigint NOT NULL CHECK (claim_revision > 0),
    subject_kind varchar(80) NOT NULL,
    subject_id varchar(200) NOT NULL,
    predicate_code varchar(80) NOT NULL CHECK (predicate_code ~ '^[A-Z][A-Z0-9_.:-]{1,79}$'),
    object_kind varchar(24) NOT NULL CHECK (object_kind IN ('ENTITY_REFERENCE','LITERAL')),
    object_reference varchar(512),
    object_value varchar(4000),
    valid_from_year bigint,
    valid_from_month smallint,
    valid_from_day smallint,
    valid_from_precision varchar(8),
    valid_from_calendar varchar(64),
    valid_from_approximate boolean,
    valid_from_expression varchar(1000),
    valid_through_year bigint,
    valid_through_month smallint,
    valid_through_day smallint,
    valid_through_precision varchar(8),
    valid_through_calendar varchar(64),
    valid_through_approximate boolean,
    valid_through_expression varchar(1000),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (tenant_id, claim_id, claim_revision),
    UNIQUE (tenant_id, assertion_id),
    FOREIGN KEY (tenant_id, claim_id, claim_revision)
        REFERENCES historical_claim_revision(tenant_id, claim_id, revision),
    CHECK (
        (object_kind = 'ENTITY_REFERENCE' AND object_reference IS NOT NULL AND btrim(object_reference) <> '' AND object_value IS NULL)
        OR
        (object_kind = 'LITERAL' AND object_value IS NOT NULL AND btrim(object_value) <> '' AND object_reference IS NULL)
    ),
    CHECK (
        (valid_from_year IS NULL AND valid_from_month IS NULL AND valid_from_day IS NULL
         AND valid_from_precision IS NULL AND valid_from_calendar IS NULL
         AND valid_from_approximate IS NULL AND valid_from_expression IS NULL
         AND valid_through_year IS NULL AND valid_through_month IS NULL AND valid_through_day IS NULL
         AND valid_through_precision IS NULL AND valid_through_calendar IS NULL
         AND valid_through_approximate IS NULL AND valid_through_expression IS NULL)
        OR
        (valid_from_year IS NOT NULL AND valid_from_month IS NOT NULL AND valid_from_day IS NOT NULL
         AND valid_from_precision IS NOT NULL AND valid_from_calendar IS NOT NULL AND valid_from_approximate IS NOT NULL
         AND valid_through_year IS NOT NULL AND valid_through_month IS NOT NULL AND valid_through_day IS NOT NULL
         AND valid_through_precision IS NOT NULL AND valid_through_calendar IS NOT NULL AND valid_through_approximate IS NOT NULL)
    ),
    CHECK (valid_from_calendar IS NULL OR valid_from_calendar = valid_through_calendar),
    CHECK (valid_from_calendar IS NULL OR valid_from_calendar ~ '^[a-z][a-z0-9._-]{1,63}$'),
    CHECK (valid_from_precision IS NULL OR valid_from_precision IN ('YEAR','MONTH','DAY')),
    CHECK (valid_through_precision IS NULL OR valid_through_precision IN ('YEAR','MONTH','DAY')),
    CHECK (valid_from_month IS NULL OR valid_from_month BETWEEN 0 AND 13),
    CHECK (valid_through_month IS NULL OR valid_through_month BETWEEN 0 AND 13),
    CHECK (valid_from_day IS NULL OR valid_from_day BETWEEN 0 AND 31),
    CHECK (valid_through_day IS NULL OR valid_through_day BETWEEN 0 AND 31),
    CHECK (valid_from_precision IS NULL OR
        (valid_from_precision = 'YEAR' AND valid_from_month = 0 AND valid_from_day = 0)
        OR (valid_from_precision = 'MONTH' AND valid_from_month BETWEEN 1 AND 13 AND valid_from_day = 0)
        OR (valid_from_precision = 'DAY' AND valid_from_month BETWEEN 1 AND 13 AND valid_from_day BETWEEN 1 AND 31)),
    CHECK (valid_through_precision IS NULL OR
        (valid_through_precision = 'YEAR' AND valid_through_month = 0 AND valid_through_day = 0)
        OR (valid_through_precision = 'MONTH' AND valid_through_month BETWEEN 1 AND 13 AND valid_through_day = 0)
        OR (valid_through_precision = 'DAY' AND valid_through_month BETWEEN 1 AND 13 AND valid_through_day BETWEEN 1 AND 31)),
    CHECK (valid_from_year IS NULL OR
        (valid_from_year, valid_from_month, valid_from_day) <=
        (valid_through_year, valid_through_month, valid_through_day))
);

CREATE INDEX historical_claim_assertion_predicate_idx
    ON historical_claim_assertion (tenant_id, predicate_code, subject_kind, subject_id);
CREATE INDEX historical_claim_assertion_object_idx
    ON historical_claim_assertion (tenant_id, object_kind, object_reference)
    WHERE object_reference IS NOT NULL;

CREATE FUNCTION numou_history_reject_claim_assertion_mutation()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'historical claim assertions are append-only';
END;
$$;
CREATE TRIGGER historical_claim_assertion_append_only
    BEFORE UPDATE OR DELETE ON historical_claim_assertion
    FOR EACH ROW EXECUTE FUNCTION numou_history_reject_claim_assertion_mutation();
CREATE TRIGGER historical_claim_assertion_no_truncate
    BEFORE TRUNCATE ON historical_claim_assertion
    FOR EACH STATEMENT EXECUTE FUNCTION numou_history_reject_claim_assertion_mutation();

ALTER TABLE historical_claim_assertion ENABLE ROW LEVEL SECURITY;
ALTER TABLE historical_claim_assertion FORCE ROW LEVEL SECURITY;
CREATE POLICY historical_claim_assertion_tenant_policy ON historical_claim_assertion
    USING (tenant_id = NULLIF(current_setting('numou.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('numou.tenant_id', true), '')::uuid);
