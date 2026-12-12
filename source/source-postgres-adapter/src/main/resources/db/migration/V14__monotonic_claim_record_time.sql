-- M14: record-time snapshots are meaningful only when revision record time never moves backwards.
CREATE FUNCTION numou_history_enforce_monotonic_claim_record_time()
RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    previous_recorded_at timestamptz;
BEGIN
    PERFORM pg_advisory_xact_lock(hashtextextended(NEW.tenant_id::text || ':' || NEW.claim_id::text, 0));
    SELECT recorded_at INTO previous_recorded_at
      FROM historical_claim_revision
     WHERE tenant_id = NEW.tenant_id AND claim_id = NEW.claim_id
     ORDER BY revision DESC
     LIMIT 1;
    IF previous_recorded_at IS NOT NULL AND NEW.recorded_at < previous_recorded_at THEN
        RAISE EXCEPTION 'claim revision record time cannot move backwards'
            USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER historical_claim_revision_monotonic_record_time
    BEFORE INSERT ON historical_claim_revision
    FOR EACH ROW EXECUTE FUNCTION numou_history_enforce_monotonic_claim_record_time();
