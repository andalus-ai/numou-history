-- M15: atomically capture claim graph projection events with authoritative source writes.
-- PostgreSQL remains authoritative; the outbox is a durable, tenant-scoped delivery log.
CREATE TABLE historical_claim_projection_outbox (
    projection_sequence bigint GENERATED ALWAYS AS IDENTITY UNIQUE,
    event_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    event_key varchar(200) NOT NULL UNIQUE,
    event_type varchar(96) NOT NULL,
    schema_version smallint NOT NULL DEFAULT 1 CHECK (schema_version >= 1),
    tenant_id uuid NOT NULL,
    aggregate_id uuid NOT NULL,
    aggregate_revision bigint NOT NULL CHECK (aggregate_revision >= 1),
    payload jsonb NOT NULL CHECK (jsonb_typeof(payload) = 'object'),
    occurred_at timestamptz NOT NULL,
    available_at timestamptz NOT NULL,
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    retry_attempts integer NOT NULL DEFAULT 0 CHECK (retry_attempts >= 0),
    lease_owner varchar(160),
    lease_until timestamptz,
    lease_token uuid,
    last_error varchar(2000),
    published_at timestamptz,
    dead_lettered_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    CHECK ((lease_owner IS NULL) = (lease_until IS NULL)),
    CHECK ((lease_owner IS NULL) = (lease_token IS NULL)),
    CHECK (published_at IS NULL OR dead_lettered_at IS NULL)
);
CREATE INDEX historical_claim_projection_outbox_tenant_sequence_idx
    ON historical_claim_projection_outbox(tenant_id, projection_sequence);
CREATE INDEX historical_claim_projection_outbox_ready_idx
    ON historical_claim_projection_outbox(available_at, created_at, event_id)
    WHERE published_at IS NULL AND dead_lettered_at IS NULL;
CREATE INDEX historical_claim_projection_outbox_lease_idx
    ON historical_claim_projection_outbox(lease_until)
    WHERE lease_owner IS NOT NULL AND published_at IS NULL AND dead_lettered_at IS NULL;
CREATE INDEX historical_claim_projection_outbox_dead_idx
    ON historical_claim_projection_outbox(dead_lettered_at, created_at, event_id)
    WHERE dead_lettered_at IS NOT NULL;

ALTER TABLE historical_claim_projection_outbox ENABLE ROW LEVEL SECURITY;
CREATE POLICY historical_claim_projection_outbox_tenant_policy
    ON historical_claim_projection_outbox
    USING (tenant_id = NULLIF(current_setting('numou.tenant_id', true), '')::uuid
        OR current_setting('numou.projection_worker', true) = 'true')
    WITH CHECK (tenant_id = NULLIF(current_setting('numou.tenant_id', true), '')::uuid
        OR current_setting('numou.projection_worker', true) = 'true');

CREATE FUNCTION protect_historical_claim_projection_outbox()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'historical claim projection events cannot be deleted';
    END IF;
    IF NEW.event_id IS DISTINCT FROM OLD.event_id
       OR NEW.event_key IS DISTINCT FROM OLD.event_key
       OR NEW.event_type IS DISTINCT FROM OLD.event_type
       OR NEW.schema_version IS DISTINCT FROM OLD.schema_version
       OR NEW.tenant_id IS DISTINCT FROM OLD.tenant_id
       OR NEW.aggregate_id IS DISTINCT FROM OLD.aggregate_id
       OR NEW.aggregate_revision IS DISTINCT FROM OLD.aggregate_revision
       OR NEW.payload IS DISTINCT FROM OLD.payload
       OR NEW.occurred_at IS DISTINCT FROM OLD.occurred_at
       OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'historical claim projection event content is immutable';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER historical_claim_projection_outbox_immutable
    BEFORE UPDATE OR DELETE ON historical_claim_projection_outbox
    FOR EACH ROW EXECUTE FUNCTION protect_historical_claim_projection_outbox();
CREATE FUNCTION reject_historical_claim_projection_outbox_truncate()
RETURNS trigger LANGUAGE plpgsql AS $
BEGIN RAISE EXCEPTION 'historical claim projection events cannot be truncated'; END;
$;
CREATE TRIGGER historical_claim_projection_outbox_no_truncate
    BEFORE TRUNCATE ON historical_claim_projection_outbox
    FOR EACH STATEMENT EXECUTE FUNCTION reject_historical_claim_projection_outbox_truncate();

CREATE FUNCTION numou_history_enqueue_claim_projection_event()
RETURNS trigger LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, public AS $$
DECLARE
    subject_kind_value text;
    subject_id_value text;
    payload_value jsonb;
    event_key_value text;
    event_type_value text;
    aggregate_id_value uuid;
    aggregate_revision_value bigint;
    event_time_value timestamptz;
BEGIN
    IF TG_TABLE_NAME = 'historical_claim_revision' THEN
        SELECT subject_kind, subject_id INTO subject_kind_value, subject_id_value
          FROM historical_claim WHERE tenant_id=NEW.tenant_id AND claim_id=NEW.claim_id;
        payload_value := jsonb_build_object(
            'tenantId', NEW.tenant_id, 'claimId', NEW.claim_id, 'revision', NEW.revision, 'subjectKind', subject_kind_value,
            'subjectId', subject_id_value, 'statement', NEW.statement, 'status', NEW.status,
            'changeReason', NEW.change_reason, 'actorRef', NEW.actor_ref,
            'recordedAt', NEW.recorded_at, 'supersededByClaimId', NEW.superseded_by_claim_id);
        event_key_value := 'historical-claim:' || NEW.claim_id::text || ':' || NEW.revision::text;
        event_type_value := 'history.claim.revision-appended';
        aggregate_id_value := NEW.claim_id;
        aggregate_revision_value := NEW.revision;
        event_time_value := NEW.recorded_at;
    ELSIF TG_TABLE_NAME = 'historical_claim_assertion' THEN
        payload_value := to_jsonb(NEW);
        event_key_value := 'historical-claim-assertion:' || NEW.claim_id::text || ':' || NEW.claim_revision::text;
        event_type_value := 'history.claim.assertion-appended';
        aggregate_id_value := NEW.claim_id;
        aggregate_revision_value := NEW.claim_revision;
        event_time_value := NEW.created_at;
    ELSIF TG_TABLE_NAME = 'historical_claim_relation' THEN
        payload_value := to_jsonb(NEW);
        event_key_value := 'historical-claim-relation:' || NEW.relation_id::text;
        event_type_value := 'history.claim.relation-appended';
        aggregate_id_value := NEW.relation_id;
        aggregate_revision_value := 1;
        event_time_value := NEW.recorded_at;
    ELSIF TG_TABLE_NAME = 'historical_claim_contradiction_resolution' THEN
        payload_value := to_jsonb(NEW);
        event_key_value := 'historical-claim-contradiction-resolution:' || NEW.relation_id::text || ':' || NEW.sequence::text;
        event_type_value := 'history.claim.contradiction-resolution-appended';
        aggregate_id_value := NEW.relation_id;
        aggregate_revision_value := NEW.sequence;
        event_time_value := NEW.recorded_at;
    ELSE
        RAISE EXCEPTION 'unsupported claim projection source table: %', TG_TABLE_NAME;
    END IF;

    INSERT INTO historical_claim_projection_outbox(
        event_key,event_type,schema_version,tenant_id,aggregate_id,aggregate_revision,
        payload,occurred_at,available_at)
    VALUES(event_key_value,event_type_value,1,NEW.tenant_id,aggregate_id_value,aggregate_revision_value,
        payload_value,event_time_value,event_time_value)
    ON CONFLICT(event_key) DO NOTHING;
    RETURN NEW;
END;
$$;

CREATE TRIGGER historical_claim_revision_projection_enqueue
    AFTER INSERT ON historical_claim_revision
    FOR EACH ROW EXECUTE FUNCTION numou_history_enqueue_claim_projection_event();
CREATE TRIGGER historical_claim_assertion_projection_enqueue
    AFTER INSERT ON historical_claim_assertion
    FOR EACH ROW EXECUTE FUNCTION numou_history_enqueue_claim_projection_event();
CREATE TRIGGER historical_claim_relation_projection_enqueue
    AFTER INSERT ON historical_claim_relation
    FOR EACH ROW EXECUTE FUNCTION numou_history_enqueue_claim_projection_event();
CREATE TRIGGER historical_claim_contradiction_resolution_projection_enqueue
    AFTER INSERT ON historical_claim_contradiction_resolution
    FOR EACH ROW EXECUTE FUNCTION numou_history_enqueue_claim_projection_event();

CREATE TABLE historical_claim_projection_replay_audit (
    replay_id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    event_id uuid NOT NULL REFERENCES historical_claim_projection_outbox(event_id),
    actor_id uuid NOT NULL,
    lifetime_attempts integer NOT NULL CHECK (lifetime_attempts >= 0),
    replayed_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE FUNCTION protect_historical_claim_projection_replay_audit()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN RAISE EXCEPTION 'historical claim projection replay audit is append-only'; END;
$$;
CREATE TRIGGER historical_claim_projection_replay_audit_immutable
    BEFORE UPDATE OR DELETE ON historical_claim_projection_replay_audit
    FOR EACH ROW EXECUTE FUNCTION protect_historical_claim_projection_replay_audit();
CREATE TRIGGER historical_claim_projection_replay_audit_no_truncate
    BEFORE TRUNCATE ON historical_claim_projection_replay_audit
    FOR EACH STATEMENT EXECUTE FUNCTION protect_historical_claim_projection_replay_audit();
