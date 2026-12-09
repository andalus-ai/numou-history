-- Align durable ingestion storage with the current idempotent request and extraction domain.
-- Legacy columns remain nullable so pre-V8 ingestion rows and dispatch history stay readable by operations.
DO $$
DECLARE constraint_row RECORD;
BEGIN
    FOR constraint_row IN
        SELECT conname
          FROM pg_constraint
         WHERE conrelid = 'historical_source_ingestion'::regclass
           AND contype = 'c'
           AND pg_get_constraintdef(oid) ILIKE '%input_kind%'
    LOOP
        EXECUTE format('ALTER TABLE historical_source_ingestion DROP CONSTRAINT %I', constraint_row.conname);
    END LOOP;
END $$;

ALTER TABLE historical_source_ingestion
    ALTER COLUMN input_kind DROP NOT NULL,
    ADD COLUMN idempotency_key varchar(200),
    ADD COLUMN original_document_ref varchar(1000),
    ADD COLUMN original_sha256 varchar(64),
    ADD COLUMN media_type varchar(200),
    ADD COLUMN extractor_id varchar(200),
    ADD COLUMN extractor_version varchar(100),
    ADD COLUMN configuration_fingerprint varchar(200);

ALTER TABLE historical_source_ingestion
    ADD CONSTRAINT historical_source_ingestion_current_contract_check CHECK (
        (idempotency_key IS NULL
            AND original_document_ref IS NULL
            AND original_sha256 IS NULL
            AND media_type IS NULL
            AND extractor_id IS NULL
            AND extractor_version IS NULL
            AND configuration_fingerprint IS NULL)
        OR
        (idempotency_key IS NOT NULL AND btrim(idempotency_key) <> ''
            AND original_document_ref IS NOT NULL AND btrim(original_document_ref) <> ''
            AND original_sha256 IS NOT NULL AND original_sha256 ~ '^[0-9a-f]{64}
            AND media_type IS NOT NULL AND btrim(media_type) <> ''
            AND extractor_id IS NOT NULL AND btrim(extractor_id) <> ''
            AND extractor_version IS NOT NULL AND btrim(extractor_version) <> ''
            AND configuration_fingerprint IS NOT NULL AND btrim(configuration_fingerprint) <> '')
    );

CREATE UNIQUE INDEX historical_source_ingestion_idempotency_idx
    ON historical_source_ingestion (tenant_id, source_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- New extraction rows use immutable references and attempt/status semantics.
-- Existing document-version columns are retained as nullable legacy metadata.
ALTER TABLE historical_source_extraction
    ALTER COLUMN extraction_kind DROP NOT NULL,
    ALTER COLUMN extractor_id DROP NOT NULL,
    ALTER COLUMN extractor_version DROP NOT NULL,
    ALTER COLUMN output_document_id DROP NOT NULL,
    ALTER COLUMN output_document_version_id DROP NOT NULL,
    ALTER COLUMN input_sha256 DROP NOT NULL,
    ALTER COLUMN output_sha256 DROP NOT NULL,
    ALTER COLUMN worker_ref DROP NOT NULL,
    ALTER COLUMN extracted_at DROP NOT NULL,
    ADD COLUMN attempt integer,
    ADD COLUMN status varchar(16),
    ADD COLUMN extracted_document_ref varchar(1000),
    ADD COLUMN extracted_sha256 varchar(64),
    ADD COLUMN extracted_media_type varchar(200),
    ADD COLUMN failure_code varchar(100),
    ADD COLUMN failure_detail varchar(2000),
    ADD COLUMN started_at timestamptz,
    ADD COLUMN completed_at timestamptz;

ALTER TABLE historical_source_extraction
    ADD CONSTRAINT historical_source_extraction_current_contract_check CHECK (
        (attempt IS NULL AND status IS NULL
            AND extracted_document_ref IS NULL AND extracted_sha256 IS NULL
            AND extracted_media_type IS NULL AND failure_code IS NULL
            AND failure_detail IS NULL AND started_at IS NULL AND completed_at IS NULL)
        OR
        (attempt IS NOT NULL AND attempt > 0 AND status IS NOT NULL AND status IN ('SUCCEEDED','PARTIAL','FAILED')
            AND started_at IS NOT NULL AND completed_at IS NOT NULL
            AND completed_at >= started_at
            AND (
                (status = 'FAILED'
                    AND extracted_document_ref IS NULL
                    AND extracted_sha256 IS NULL
                    AND extracted_media_type IS NULL
                    AND failure_code IS NOT NULL)
                OR
                (status IN ('SUCCEEDED','PARTIAL')
                    AND extracted_document_ref IS NOT NULL AND btrim(extracted_document_ref) <> ''
                    AND extracted_sha256 IS NOT NULL AND extracted_sha256 ~ '^[0-9a-f]{64}
                    AND extracted_media_type IS NOT NULL AND btrim(extracted_media_type) <> ''
                    AND failure_code IS NULL)
            ))
    );

CREATE UNIQUE INDEX historical_source_extraction_attempt_idx
    ON historical_source_extraction (tenant_id, ingestion_id, attempt)
    WHERE attempt IS NOT NULL;
CREATE INDEX historical_source_extraction_current_order_idx
    ON historical_source_extraction (tenant_id, ingestion_id, completed_at, extraction_id)
    WHERE attempt IS NOT NULL;

            AND media_type IS NOT NULL AND btrim(media_type) <> ''
            AND extractor_id IS NOT NULL AND btrim(extractor_id) <> ''
            AND extractor_version IS NOT NULL AND btrim(extractor_version) <> ''
            AND configuration_fingerprint IS NOT NULL AND btrim(configuration_fingerprint) <> '')
    );

CREATE UNIQUE INDEX historical_source_ingestion_idempotency_idx
    ON historical_source_ingestion (tenant_id, source_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- New extraction rows use immutable references and attempt/status semantics.
-- Existing document-version columns are retained as nullable legacy metadata.
ALTER TABLE historical_source_extraction
    ALTER COLUMN extraction_kind DROP NOT NULL,
    ALTER COLUMN extractor_id DROP NOT NULL,
    ALTER COLUMN extractor_version DROP NOT NULL,
    ALTER COLUMN output_document_id DROP NOT NULL,
    ALTER COLUMN output_document_version_id DROP NOT NULL,
    ALTER COLUMN input_sha256 DROP NOT NULL,
    ALTER COLUMN output_sha256 DROP NOT NULL,
    ALTER COLUMN worker_ref DROP NOT NULL,
    ALTER COLUMN extracted_at DROP NOT NULL,
    ADD COLUMN attempt integer,
    ADD COLUMN status varchar(16),
    ADD COLUMN extracted_document_ref varchar(1000),
    ADD COLUMN extracted_sha256 varchar(64),
    ADD COLUMN extracted_media_type varchar(200),
    ADD COLUMN failure_code varchar(100),
    ADD COLUMN failure_detail varchar(2000),
    ADD COLUMN started_at timestamptz,
    ADD COLUMN completed_at timestamptz;

ALTER TABLE historical_source_extraction
    ADD CONSTRAINT historical_source_extraction_current_contract_check CHECK (
        (attempt IS NULL AND status IS NULL
            AND extracted_document_ref IS NULL AND extracted_sha256 IS NULL
            AND extracted_media_type IS NULL AND failure_code IS NULL
            AND failure_detail IS NULL AND started_at IS NULL AND completed_at IS NULL)
        OR
        (attempt > 0 AND status IN ('SUCCEEDED','PARTIAL','FAILED')
            AND started_at IS NOT NULL AND completed_at IS NOT NULL
            AND completed_at >= started_at
            AND (
                (status = 'FAILED'
                    AND extracted_document_ref IS NULL
                    AND extracted_sha256 IS NULL
                    AND extracted_media_type IS NULL
                    AND failure_code IS NOT NULL)
                OR
                (status IN ('SUCCEEDED','PARTIAL')
                    AND extracted_document_ref IS NOT NULL AND btrim(extracted_document_ref) <> ''
                    AND extracted_sha256 ~ '^[0-9a-f]{64}$'
                    AND extracted_media_type IS NOT NULL AND btrim(extracted_media_type) <> ''
                    AND failure_code IS NULL)
            ))
    );

CREATE UNIQUE INDEX historical_source_extraction_attempt_idx
    ON historical_source_extraction (tenant_id, ingestion_id, attempt)
    WHERE attempt IS NOT NULL;
CREATE INDEX historical_source_extraction_current_order_idx
    ON historical_source_extraction (tenant_id, ingestion_id, completed_at, extraction_id)
    WHERE attempt IS NOT NULL;

                    AND extracted_media_type IS NOT NULL AND btrim(extracted_media_type) <> ''
                    AND failure_code IS NULL)
            ))
    );

CREATE UNIQUE INDEX historical_source_extraction_attempt_idx
    ON historical_source_extraction (tenant_id, ingestion_id, attempt)
    WHERE attempt IS NOT NULL;
CREATE INDEX historical_source_extraction_current_order_idx
    ON historical_source_extraction (tenant_id, ingestion_id, completed_at, extraction_id)
    WHERE attempt IS NOT NULL;

            AND media_type IS NOT NULL AND btrim(media_type) <> ''
            AND extractor_id IS NOT NULL AND btrim(extractor_id) <> ''
            AND extractor_version IS NOT NULL AND btrim(extractor_version) <> ''
            AND configuration_fingerprint IS NOT NULL AND btrim(configuration_fingerprint) <> '')
    );

CREATE UNIQUE INDEX historical_source_ingestion_idempotency_idx
    ON historical_source_ingestion (tenant_id, source_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

-- New extraction rows use immutable references and attempt/status semantics.
-- Existing document-version columns are retained as nullable legacy metadata.
ALTER TABLE historical_source_extraction
    ALTER COLUMN extraction_kind DROP NOT NULL,
    ALTER COLUMN extractor_id DROP NOT NULL,
    ALTER COLUMN extractor_version DROP NOT NULL,
    ALTER COLUMN output_document_id DROP NOT NULL,
    ALTER COLUMN output_document_version_id DROP NOT NULL,
    ALTER COLUMN input_sha256 DROP NOT NULL,
    ALTER COLUMN output_sha256 DROP NOT NULL,
    ALTER COLUMN worker_ref DROP NOT NULL,
    ALTER COLUMN extracted_at DROP NOT NULL,
    ADD COLUMN attempt integer,
    ADD COLUMN status varchar(16),
    ADD COLUMN extracted_document_ref varchar(1000),
    ADD COLUMN extracted_sha256 varchar(64),
    ADD COLUMN extracted_media_type varchar(200),
    ADD COLUMN failure_code varchar(100),
    ADD COLUMN failure_detail varchar(2000),
    ADD COLUMN started_at timestamptz,
    ADD COLUMN completed_at timestamptz;

ALTER TABLE historical_source_extraction
    ADD CONSTRAINT historical_source_extraction_current_contract_check CHECK (
        (attempt IS NULL AND status IS NULL
            AND extracted_document_ref IS NULL AND extracted_sha256 IS NULL
            AND extracted_media_type IS NULL AND failure_code IS NULL
            AND failure_detail IS NULL AND started_at IS NULL AND completed_at IS NULL)
        OR
        (attempt > 0 AND status IN ('SUCCEEDED','PARTIAL','FAILED')
            AND started_at IS NOT NULL AND completed_at IS NOT NULL
            AND completed_at >= started_at
            AND (
                (status = 'FAILED'
                    AND extracted_document_ref IS NULL
                    AND extracted_sha256 IS NULL
                    AND extracted_media_type IS NULL
                    AND failure_code IS NOT NULL)
                OR
                (status IN ('SUCCEEDED','PARTIAL')
                    AND extracted_document_ref IS NOT NULL AND btrim(extracted_document_ref) <> ''
                    AND extracted_sha256 ~ '^[0-9a-f]{64}$'
                    AND extracted_media_type IS NOT NULL AND btrim(extracted_media_type) <> ''
                    AND failure_code IS NULL)
            ))
    );

CREATE UNIQUE INDEX historical_source_extraction_attempt_idx
    ON historical_source_extraction (tenant_id, ingestion_id, attempt)
    WHERE attempt IS NOT NULL;
CREATE INDEX historical_source_extraction_current_order_idx
    ON historical_source_extraction (tenant_id, ingestion_id, completed_at, extraction_id)
    WHERE attempt IS NOT NULL;
