-- BizChefs One — Incremental Security & Sync Hardening Migration (002)
-- Safe to run on top of an existing 001 deployment without resetting or deleting any data.

BEGIN;

ALTER TABLE IF EXISTS public.businesses
    ADD COLUMN IF NOT EXISTS updated_at bigint NOT NULL DEFAULT ((extract(epoch from now()) * 1000)::bigint);
ALTER TABLE IF EXISTS public.business_members
    ADD COLUMN IF NOT EXISTS updated_at bigint NOT NULL DEFAULT ((extract(epoch from now()) * 1000)::bigint);
ALTER TABLE IF EXISTS public.ai_agents
    ADD COLUMN IF NOT EXISTS updated_at bigint NOT NULL DEFAULT ((extract(epoch from now()) * 1000)::bigint);
ALTER TABLE IF EXISTS public.business_tasks
    ADD COLUMN IF NOT EXISTS updated_at bigint NOT NULL DEFAULT ((extract(epoch from now()) * 1000)::bigint);
ALTER TABLE IF EXISTS public.approval_requests
    ADD COLUMN IF NOT EXISTS updated_at bigint NOT NULL DEFAULT ((extract(epoch from now()) * 1000)::bigint);

-- Ensure authenticated users cannot reset or decrease their own ai_daily_usage quota via REST
REVOKE INSERT, UPDATE, DELETE ON public.ai_daily_usage FROM authenticated;
GRANT SELECT ON public.ai_daily_usage TO authenticated;
DROP POLICY IF EXISTS ai_daily_usage_isolation ON public.ai_daily_usage;
DROP POLICY IF EXISTS ai_daily_usage_select_only ON public.ai_daily_usage;
CREATE POLICY ai_daily_usage_select_only ON public.ai_daily_usage
    FOR SELECT USING (auth.uid() = owner_id);

CREATE OR REPLACE FUNCTION public.consume_ai_daily_quota(p_cap integer DEFAULT 50)
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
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
GRANT EXECUTE ON FUNCTION public.consume_ai_daily_quota(integer) TO authenticated;

COMMIT;
