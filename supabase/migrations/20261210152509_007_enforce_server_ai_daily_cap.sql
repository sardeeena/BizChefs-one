-- BizChefs One — Enforce Server-Side AI Daily Cap (007)
-- The Gemini Edge Function currently allows 50 requests/day.
-- Prevent callers from raising p_cap above the configured free-tier limit.
BEGIN;

CREATE OR REPLACE FUNCTION public.consume_ai_daily_quota(p_cap integer DEFAULT 50)
RETURNS integer
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path = pg_catalog, public, auth
AS $$
DECLARE
    v_owner uuid := auth.uid();
    v_today date := (now() AT TIME ZONE 'UTC')::date;
    v_next integer;
    v_effective_cap integer := GREATEST(1, LEAST(COALESCE(p_cap, 50), 50));
BEGIN
    IF v_owner IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    INSERT INTO public.ai_daily_usage (owner_id, usage_day, request_count, updated_at)
    VALUES (v_owner, v_today, 1, now())
    ON CONFLICT (owner_id, usage_day) DO UPDATE
        SET request_count = public.ai_daily_usage.request_count + 1,
            updated_at = now()
        WHERE public.ai_daily_usage.request_count < v_effective_cap
    RETURNING request_count INTO v_next;

    IF v_next IS NULL THEN
        RETURN -1;
    END IF;
    RETURN v_next;
END;
$$;

REVOKE ALL ON FUNCTION public.consume_ai_daily_quota(integer) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.consume_ai_daily_quota(integer) TO authenticated;

COMMIT;
