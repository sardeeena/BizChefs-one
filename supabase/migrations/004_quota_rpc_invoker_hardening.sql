-- BizChefs One — Quota RPC Invoker Hardening Migration (004)
-- Aligns public.consume_ai_daily_quota(integer) as SECURITY INVOKER with caller RLS enforcement
-- and monotonic anti-reset protection on public.ai_daily_usage.

BEGIN;

-- 1. Enforce strictly monotonic UTC quota counting even under caller-scoped RLS
CREATE OR REPLACE FUNCTION public.enforce_ai_daily_usage_monotonic()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = public, pg_temp
AS $$
DECLARE
    v_today date := (now() AT TIME ZONE 'UTC')::date;
BEGIN
    IF NEW.usage_day IS DISTINCT FROM v_today THEN
        RAISE EXCEPTION 'ai_daily_usage.usage_day must match current UTC date.';
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.request_count IS DISTINCT FROM 1 THEN
            RAISE EXCEPTION 'Initial ai_daily_usage.request_count must equal 1.';
        END IF;
    ELSIF TG_OP = 'UPDATE' THEN
        IF NEW.owner_id IS DISTINCT FROM OLD.owner_id OR NEW.usage_day IS DISTINCT FROM OLD.usage_day THEN
            RAISE EXCEPTION 'ai_daily_usage owner_id and usage_day are immutable.';
        END IF;
        IF NEW.request_count IS DISTINCT FROM OLD.request_count + 1 THEN
            RAISE EXCEPTION 'ai_daily_usage.request_count can only increment atomically by 1.';
        END IF;
    END IF;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_ai_daily_usage_monotonic ON public.ai_daily_usage;
CREATE TRIGGER trg_ai_daily_usage_monotonic
    BEFORE INSERT OR UPDATE ON public.ai_daily_usage
    FOR EACH ROW EXECUTE FUNCTION public.enforce_ai_daily_usage_monotonic();

-- 2. Scoped authenticated permissions + RLS policies (DELETE remains revoked)
REVOKE ALL ON public.ai_daily_usage FROM anon, PUBLIC;
GRANT SELECT, INSERT, UPDATE ON public.ai_daily_usage TO authenticated;

DROP POLICY IF EXISTS ai_daily_usage_select_only ON public.ai_daily_usage;
DROP POLICY IF EXISTS ai_daily_usage_select_own ON public.ai_daily_usage;
CREATE POLICY ai_daily_usage_select_own ON public.ai_daily_usage
    FOR SELECT TO authenticated
    USING ((select auth.uid()) = owner_id);

DROP POLICY IF EXISTS ai_daily_usage_insert_own ON public.ai_daily_usage;
CREATE POLICY ai_daily_usage_insert_own ON public.ai_daily_usage
    FOR INSERT TO authenticated
    WITH CHECK (
        (select auth.uid()) = owner_id
        AND usage_day = (now() AT TIME ZONE 'UTC')::date
        AND request_count = 1
    );

DROP POLICY IF EXISTS ai_daily_usage_update_own ON public.ai_daily_usage;
CREATE POLICY ai_daily_usage_update_own ON public.ai_daily_usage
    FOR UPDATE TO authenticated
    USING (
        (select auth.uid()) = owner_id
        AND usage_day = (now() AT TIME ZONE 'UTC')::date
    )
    WITH CHECK (
        (select auth.uid()) = owner_id
        AND usage_day = (now() AT TIME ZONE 'UTC')::date
    );

-- 3. Convert consume_ai_daily_quota to SECURITY INVOKER with caller auth.uid() guard
CREATE OR REPLACE FUNCTION public.consume_ai_daily_quota(p_cap integer DEFAULT 50)
RETURNS integer
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_owner uuid := auth.uid();
    v_today date := (now() AT TIME ZONE 'UTC')::date;
    v_next integer;
BEGIN
    IF v_owner IS NULL THEN
        RAISE EXCEPTION 'Authentication required';
    END IF;

    INSERT INTO public.ai_daily_usage (owner_id, usage_day, request_count, updated_at)
    VALUES (v_owner, v_today, 1, now())
    ON CONFLICT (owner_id, usage_day) DO UPDATE
        SET request_count = public.ai_daily_usage.request_count + 1,
            updated_at = now()
        WHERE public.ai_daily_usage.request_count < GREATEST(1, LEAST(p_cap, 500))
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
