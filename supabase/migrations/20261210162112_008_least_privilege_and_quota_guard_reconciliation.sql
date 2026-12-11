-- BizChefs One — Least Privilege & Quota Guard Reconciliation (008)
-- Reconciles the live database's stricter quota trigger and least-privilege grants.
BEGIN;

REVOKE TRUNCATE, TRIGGER, REFERENCES
ON ALL TABLES IN SCHEMA public
FROM authenticated;

REVOKE UPDATE, DELETE
ON TABLE public.financial_records, public.audit_events, public.automation_logs
FROM authenticated;

REVOKE DELETE
ON TABLE public.ai_daily_usage
FROM authenticated;

REVOKE ALL
ON TABLE public.telegram_updates_dedup
FROM authenticated;
GRANT SELECT
ON TABLE public.telegram_updates_dedup
TO authenticated;

CREATE OR REPLACE FUNCTION public.enforce_ai_daily_usage_quota()
RETURNS trigger
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path = pg_catalog, public, auth
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_today date := (now() AT TIME ZONE 'UTC')::date;
BEGIN
    IF v_uid IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.owner_id IS DISTINCT FROM v_uid
           OR NEW.usage_day IS DISTINCT FROM v_today
           OR NEW.request_count <> 1 THEN
            RAISE EXCEPTION 'Invalid quota row initialization';
        END IF;
    ELSE
        IF OLD.owner_id IS DISTINCT FROM v_uid
           OR NEW.owner_id IS DISTINCT FROM OLD.owner_id
           OR NEW.usage_day IS DISTINCT FROM OLD.usage_day
           OR NEW.usage_day IS DISTINCT FROM v_today
           OR NEW.request_count <> OLD.request_count + 1
           OR NEW.request_count > 50 THEN
            RAISE EXCEPTION 'Quota rows may only increment once up to 50 per UTC day';
        END IF;
    END IF;

    NEW.updated_at := now();
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_ai_daily_usage_monotonic ON public.ai_daily_usage;
DROP TRIGGER IF EXISTS trg_ai_daily_usage_quota_guard ON public.ai_daily_usage;
CREATE TRIGGER trg_ai_daily_usage_quota_guard
BEFORE INSERT OR UPDATE ON public.ai_daily_usage
FOR EACH ROW EXECUTE FUNCTION public.enforce_ai_daily_usage_quota();

DROP FUNCTION IF EXISTS public.enforce_ai_daily_usage_monotonic();

COMMIT;
