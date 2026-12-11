-- BizChefs One — Free-Tier Supabase PostgreSQL Schema & Row-Level Security
-- Isolated dedicated backend schema for com.bizchefs.one only.
-- Never share or reuse databases belonging to Awesome Adventure Tours, KemetSpirit, or other products.

BEGIN;

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- 1. Owner Workspaces
CREATE TABLE IF NOT EXISTS public.owner_workspaces (
    owner_id uuid PRIMARY KEY REFERENCES auth.users(id) ON DELETE RESTRICT,
    owner_name text NOT NULL CHECK (char_length(trim(owner_name)) BETWEEN 2 AND 80),
    created_at bigint NOT NULL,
    updated_at bigint NOT NULL
);

-- 2. Isolated Businesses
CREATE TABLE IF NOT EXISTS public.businesses (
    id text PRIMARY KEY,
    owner_id uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE RESTRICT,
    name text NOT NULL CHECK (char_length(trim(name)) BETWEEN 2 AND 80),
    industry text NOT NULL,
    currency text NOT NULL CHECK (currency IN ('USD', 'EGP', 'AED', 'SAR', 'EUR', 'GBP', 'KWD', 'JPY')),
    description text NOT NULL DEFAULT '',
    active boolean NOT NULL DEFAULT true,
    created_at bigint NOT NULL,
    updated_at bigint NOT NULL DEFAULT ((extract(epoch from now()) * 1000)::bigint)
);
CREATE INDEX IF NOT EXISTS idx_businesses_owner ON public.businesses(owner_id, updated_at);

-- 3. Business Members
CREATE TABLE IF NOT EXISTS public.business_members (
    id text PRIMARY KEY,
    owner_id uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE RESTRICT,
    business_id text NOT NULL REFERENCES public.businesses(id) ON DELETE RESTRICT,
    full_name text NOT NULL,
    email text NOT NULL DEFAULT '',
    role text NOT NULL CHECK (role IN ('OWNER', 'MANAGER', 'OPERATOR', 'VIEWER')),
    can_approve_agent_actions boolean NOT NULL DEFAULT false,
    added_at bigint NOT NULL,
    updated_at bigint NOT NULL DEFAULT ((extract(epoch from now()) * 1000)::bigint)
);
CREATE INDEX IF NOT EXISTS idx_business_members_owner ON public.business_members(owner_id, business_id);

-- 4. AI Employees & Personal Operator
CREATE TABLE IF NOT EXISTS public.ai_agents (
    id text PRIMARY KEY,
    owner_id uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE RESTRICT,
    business_id text NULL REFERENCES public.businesses(id) ON DELETE RESTRICT,
    name text NOT NULL,
    role text NOT NULL,
    responsibilities text NOT NULL,
    permissions_csv text NOT NULL,
    require_owner_approval boolean NOT NULL DEFAULT true,
    status text NOT NULL CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    last_active_at bigint NULL,
    created_at bigint NOT NULL,
    updated_at bigint NOT NULL DEFAULT ((extract(epoch from now()) * 1000)::bigint)
);
CREATE INDEX IF NOT EXISTS idx_ai_agents_owner ON public.ai_agents(owner_id, business_id);

-- 5. Business Tasks
CREATE TABLE IF NOT EXISTS public.business_tasks (
    id text PRIMARY KEY,
    owner_id uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE RESTRICT,
    business_id text NULL REFERENCES public.businesses(id) ON DELETE RESTRICT,
    assigned_agent_id text NULL REFERENCES public.ai_agents(id) ON DELETE SET NULL,
    title text NOT NULL CHECK (char_length(trim(title)) BETWEEN 1 AND 160),
    notes text NOT NULL DEFAULT '',
    status text NOT NULL CHECK (status IN ('PENDING', 'IN_PROGRESS', 'COMPLETED', 'BLOCKED')),
    priority text NOT NULL CHECK (priority IN ('HIGH', 'MEDIUM', 'LOW')),
    due_at bigint NOT NULL,
    created_at bigint NOT NULL,
    updated_at bigint NOT NULL DEFAULT ((extract(epoch from now()) * 1000)::bigint)
);
CREATE INDEX IF NOT EXISTS idx_business_tasks_owner ON public.business_tasks(owner_id, business_id, updated_at);

-- 6. Owner Approval Requests
CREATE TABLE IF NOT EXISTS public.approval_requests (
    id text PRIMARY KEY,
    owner_id uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE RESTRICT,
    business_id text NULL REFERENCES public.businesses(id) ON DELETE RESTRICT,
    agent_id text NOT NULL REFERENCES public.ai_agents(id) ON DELETE RESTRICT,
    agent_name text NOT NULL,
    action_id text NOT NULL UNIQUE,
    action_type text NOT NULL,
    summary text NOT NULL,
    payload_json text NOT NULL,
    payload_hash text NOT NULL,
    status text NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'EXPIRED')),
    expires_at bigint NOT NULL,
    created_at bigint NOT NULL,
    resolved_at bigint NULL,
    resolved_by text NULL,
    execution_outcome text NULL,
    updated_at bigint NOT NULL DEFAULT ((extract(epoch from now()) * 1000)::bigint)
);
CREATE INDEX IF NOT EXISTS idx_approvals_owner ON public.approval_requests(owner_id, status);

-- 7. Append-Only Financial Records (Protected against updates & deletes)
CREATE TABLE IF NOT EXISTS public.financial_records (
    id text PRIMARY KEY,
    owner_id uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE RESTRICT,
    business_id text NOT NULL REFERENCES public.businesses(id) ON DELETE RESTRICT,
    entry_type text NOT NULL CHECK (entry_type IN ('REVENUE', 'EXPENSE', 'INVOICE')),
    title text NOT NULL,
    amount_cents bigint NOT NULL CHECK (amount_cents > 0),
    currency text NOT NULL,
    verified_source text NOT NULL,
    recorded_at bigint NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_financial_owner ON public.financial_records(owner_id, business_id, recorded_at DESC);

-- 8. Append-Only Security Audit Events
CREATE TABLE IF NOT EXISTS public.audit_events (
    id text PRIMARY KEY,
    owner_id uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE RESTRICT,
    actor_id text NOT NULL,
    actor_role text NOT NULL,
    business_id text NULL REFERENCES public.businesses(id) ON DELETE RESTRICT,
    action text NOT NULL,
    outcome text NOT NULL,
    details text NOT NULL,
    timestamp bigint NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_audit_owner ON public.audit_events(owner_id, timestamp DESC);

-- 9. Automation Rules & Append-Only Automation Execution Logs
CREATE TABLE IF NOT EXISTS public.automation_rules (
    id text PRIMARY KEY,
    owner_id uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE RESTRICT,
    business_id text NULL REFERENCES public.businesses(id) ON DELETE RESTRICT,
    name text NOT NULL,
    trigger text NOT NULL,
    condition_text text NOT NULL DEFAULT '',
    action text NOT NULL,
    require_approval boolean NOT NULL DEFAULT true,
    enabled boolean NOT NULL DEFAULT true,
    max_retries integer NOT NULL DEFAULT 1,
    last_run_at bigint NULL,
    created_at bigint NOT NULL,
    updated_at bigint NOT NULL DEFAULT ((extract(epoch from now()) * 1000)::bigint)
);
CREATE INDEX IF NOT EXISTS idx_automation_rules_owner ON public.automation_rules(owner_id, business_id);

CREATE TABLE IF NOT EXISTS public.automation_logs (
    id text PRIMARY KEY,
    owner_id uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE RESTRICT,
    rule_id text NOT NULL REFERENCES public.automation_rules(id) ON DELETE RESTRICT,
    rule_name text NOT NULL,
    business_id text NULL REFERENCES public.businesses(id) ON DELETE RESTRICT,
    idempotency_key text NOT NULL,
    outcome text NOT NULL,
    attempt_count integer NOT NULL DEFAULT 1,
    succeeded boolean NOT NULL DEFAULT false,
    message text NOT NULL DEFAULT '',
    timestamp bigint NOT NULL,
    UNIQUE (owner_id, idempotency_key)
);
CREATE INDEX IF NOT EXISTS idx_automation_logs_owner ON public.automation_logs(owner_id, timestamp DESC);

-- 10. Channel Configs & Notifications
CREATE TABLE IF NOT EXISTS public.channel_configs (
    id text PRIMARY KEY,
    owner_id uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE RESTRICT,
    channel_name text NOT NULL,
    configured_account text NOT NULL DEFAULT '',
    connected boolean NOT NULL DEFAULT false,
    updated_at bigint NOT NULL,
    UNIQUE (owner_id, channel_name)
);

CREATE TABLE IF NOT EXISTS public.notifications (
    id text PRIMARY KEY,
    owner_id uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE RESTRICT,
    business_id text NULL REFERENCES public.businesses(id) ON DELETE RESTRICT,
    title text NOT NULL,
    body text NOT NULL,
    severity text NOT NULL,
    is_read boolean NOT NULL DEFAULT false,
    created_at bigint NOT NULL,
    updated_at bigint NOT NULL DEFAULT ((extract(epoch from now()) * 1000)::bigint)
);
CREATE INDEX IF NOT EXISTS idx_notifications_owner ON public.notifications(owner_id, created_at DESC);

-- 11. Daily AI Free-Tier Usage Tracking (Server-side atomic rate & quota enforcement)
CREATE TABLE IF NOT EXISTS public.ai_daily_usage (
    owner_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE RESTRICT,
    usage_day date NOT NULL DEFAULT CURRENT_DATE,
    request_count integer NOT NULL DEFAULT 0 CHECK (request_count >= 0),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (owner_id, usage_day)
);

-- 12. Telegram Authorized Chats & Webhook Deduplication
CREATE TABLE IF NOT EXISTS public.authorized_telegram_chats (
    owner_id uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE RESTRICT,
    chat_id text NOT NULL,
    chat_label text NOT NULL DEFAULT '',
    enabled boolean NOT NULL DEFAULT true,
    created_at bigint NOT NULL DEFAULT ((extract(epoch from now()) * 1000)::bigint),
    PRIMARY KEY (owner_id, chat_id)
);

CREATE TABLE IF NOT EXISTS public.telegram_updates_dedup (
    owner_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE RESTRICT,
    update_id bigint NOT NULL,
    chat_id text NOT NULL,
    message_id bigint NOT NULL,
    sender_label text NOT NULL DEFAULT '',
    message_text text NOT NULL DEFAULT '',
    direction text NOT NULL DEFAULT 'INBOUND' CHECK (direction IN ('INBOUND', 'OUTBOUND')),
    received_at bigint NOT NULL,
    PRIMARY KEY (owner_id, update_id),
    UNIQUE (owner_id, chat_id, message_id)
);
CREATE INDEX IF NOT EXISTS idx_tg_dedup_owner_time ON public.telegram_updates_dedup(owner_id, received_at DESC);

-- Atomic server-side quota consumption RPC (prevents race conditions & client quota reset)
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

-- Immutability guards on append-only tables & immutable owner_id triggers
CREATE OR REPLACE FUNCTION public.prevent_append_only_mutation()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'Table % is append-only; UPDATE and DELETE are prohibited.', TG_TABLE_NAME;
END;
$$;

CREATE OR REPLACE FUNCTION public.enforce_owner_and_business_integrity()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND NEW.owner_id IS DISTINCT FROM OLD.owner_id THEN
        RAISE EXCEPTION 'owner_id is immutable once created.';
    END IF;

    IF TG_TABLE_NAME IN ('business_members', 'financial_records') THEN
        IF NOT EXISTS (
            SELECT 1 FROM public.businesses b
            WHERE b.id = NEW.business_id AND b.owner_id = NEW.owner_id
        ) THEN
            RAISE EXCEPTION 'Referenced business % does not belong to owner %', NEW.business_id, NEW.owner_id;
        END IF;
    ELSIF TG_TABLE_NAME IN ('ai_agents', 'business_tasks', 'approval_requests', 'audit_events', 'automation_rules', 'notifications') THEN
        IF NEW.business_id IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM public.businesses b
            WHERE b.id = NEW.business_id AND b.owner_id = NEW.owner_id
        ) THEN
            RAISE EXCEPTION 'Referenced business % does not belong to owner %', NEW.business_id, NEW.owner_id;
        END IF;
    END IF;

    IF TG_TABLE_NAME = 'approval_requests' THEN
        IF NOT EXISTS (
            SELECT 1 FROM public.ai_agents a
            WHERE a.id = NEW.agent_id AND a.owner_id = NEW.owner_id
        ) THEN
            RAISE EXCEPTION 'Referenced agent % does not belong to owner %', NEW.agent_id, NEW.owner_id;
        END IF;
    END IF;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_financial_records_immutable ON public.financial_records;
CREATE TRIGGER trg_financial_records_immutable
    BEFORE UPDATE OR DELETE ON public.financial_records
    FOR EACH ROW EXECUTE FUNCTION public.prevent_append_only_mutation();

DROP TRIGGER IF EXISTS trg_audit_events_immutable ON public.audit_events;
CREATE TRIGGER trg_audit_events_immutable
    BEFORE UPDATE OR DELETE ON public.audit_events
    FOR EACH ROW EXECUTE FUNCTION public.prevent_append_only_mutation();

DROP TRIGGER IF EXISTS trg_automation_logs_immutable ON public.automation_logs;
CREATE TRIGGER trg_automation_logs_immutable
    BEFORE UPDATE OR DELETE ON public.automation_logs
    FOR EACH ROW EXECUTE FUNCTION public.prevent_append_only_mutation();

DROP TRIGGER IF EXISTS trg_businesses_owner_guard ON public.businesses;
CREATE TRIGGER trg_businesses_owner_guard BEFORE UPDATE ON public.businesses
    FOR EACH ROW EXECUTE FUNCTION public.enforce_owner_and_business_integrity();

DROP TRIGGER IF EXISTS trg_business_members_owner_guard ON public.business_members;
CREATE TRIGGER trg_business_members_owner_guard BEFORE INSERT OR UPDATE ON public.business_members
    FOR EACH ROW EXECUTE FUNCTION public.enforce_owner_and_business_integrity();

DROP TRIGGER IF EXISTS trg_ai_agents_owner_guard ON public.ai_agents;
CREATE TRIGGER trg_ai_agents_owner_guard BEFORE INSERT OR UPDATE ON public.ai_agents
    FOR EACH ROW EXECUTE FUNCTION public.enforce_owner_and_business_integrity();

DROP TRIGGER IF EXISTS trg_business_tasks_owner_guard ON public.business_tasks;
CREATE TRIGGER trg_business_tasks_owner_guard BEFORE INSERT OR UPDATE ON public.business_tasks
    FOR EACH ROW EXECUTE FUNCTION public.enforce_owner_and_business_integrity();

DROP TRIGGER IF EXISTS trg_approval_requests_owner_guard ON public.approval_requests;
CREATE TRIGGER trg_approval_requests_owner_guard BEFORE INSERT OR UPDATE ON public.approval_requests
    FOR EACH ROW EXECUTE FUNCTION public.enforce_owner_and_business_integrity();

DROP TRIGGER IF EXISTS trg_financial_records_owner_guard ON public.financial_records;
CREATE TRIGGER trg_financial_records_owner_guard BEFORE INSERT ON public.financial_records
    FOR EACH ROW EXECUTE FUNCTION public.enforce_owner_and_business_integrity();

DROP TRIGGER IF EXISTS trg_audit_events_owner_guard ON public.audit_events;
CREATE TRIGGER trg_audit_events_owner_guard BEFORE INSERT ON public.audit_events
    FOR EACH ROW EXECUTE FUNCTION public.enforce_owner_and_business_integrity();

-- Enable Strict Row Level Security on every table
ALTER TABLE public.owner_workspaces ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.businesses ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.business_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ai_agents ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.business_tasks ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.approval_requests ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.financial_records ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.audit_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.automation_rules ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.automation_logs ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.channel_configs ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.notifications ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ai_daily_usage ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.authorized_telegram_chats ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.telegram_updates_dedup ENABLE ROW LEVEL SECURITY;

-- Owner-only policies (idempotent DROP + CREATE)
DROP POLICY IF EXISTS owner_workspaces_isolation ON public.owner_workspaces;
CREATE POLICY owner_workspaces_isolation ON public.owner_workspaces
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

DROP POLICY IF EXISTS businesses_isolation ON public.businesses;
CREATE POLICY businesses_isolation ON public.businesses
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

DROP POLICY IF EXISTS business_members_isolation ON public.business_members;
CREATE POLICY business_members_isolation ON public.business_members
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

DROP POLICY IF EXISTS ai_agents_isolation ON public.ai_agents;
CREATE POLICY ai_agents_isolation ON public.ai_agents
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

DROP POLICY IF EXISTS business_tasks_isolation ON public.business_tasks;
CREATE POLICY business_tasks_isolation ON public.business_tasks
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

DROP POLICY IF EXISTS approval_requests_isolation ON public.approval_requests;
CREATE POLICY approval_requests_isolation ON public.approval_requests
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

DROP POLICY IF EXISTS financial_records_select_insert ON public.financial_records;
CREATE POLICY financial_records_select_insert ON public.financial_records
    FOR SELECT USING (auth.uid() = owner_id);
DROP POLICY IF EXISTS financial_records_insert_only ON public.financial_records;
CREATE POLICY financial_records_insert_only ON public.financial_records
    FOR INSERT WITH CHECK (auth.uid() = owner_id);

DROP POLICY IF EXISTS audit_events_select_insert ON public.audit_events;
CREATE POLICY audit_events_select_insert ON public.audit_events
    FOR SELECT USING (auth.uid() = owner_id);
DROP POLICY IF EXISTS audit_events_insert_only ON public.audit_events;
CREATE POLICY audit_events_insert_only ON public.audit_events
    FOR INSERT WITH CHECK (auth.uid() = owner_id);

DROP POLICY IF EXISTS automation_rules_isolation ON public.automation_rules;
CREATE POLICY automation_rules_isolation ON public.automation_rules
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

DROP POLICY IF EXISTS automation_logs_select_insert ON public.automation_logs;
CREATE POLICY automation_logs_select_insert ON public.automation_logs
    FOR SELECT USING (auth.uid() = owner_id);
DROP POLICY IF EXISTS automation_logs_insert_only ON public.automation_logs;
CREATE POLICY automation_logs_insert_only ON public.automation_logs
    FOR INSERT WITH CHECK (auth.uid() = owner_id);

DROP POLICY IF EXISTS channel_configs_isolation ON public.channel_configs;
CREATE POLICY channel_configs_isolation ON public.channel_configs
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

DROP POLICY IF EXISTS notifications_isolation ON public.notifications;
CREATE POLICY notifications_isolation ON public.notifications
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

DROP POLICY IF EXISTS ai_daily_usage_select_only ON public.ai_daily_usage;
CREATE POLICY ai_daily_usage_select_only ON public.ai_daily_usage
    FOR SELECT USING (auth.uid() = owner_id);

DROP POLICY IF EXISTS authorized_telegram_chats_isolation ON public.authorized_telegram_chats;
CREATE POLICY authorized_telegram_chats_isolation ON public.authorized_telegram_chats
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

DROP POLICY IF EXISTS telegram_updates_select_only ON public.telegram_updates_dedup;
CREATE POLICY telegram_updates_select_only ON public.telegram_updates_dedup
    FOR SELECT USING (auth.uid() = owner_id);

-- Explicit least-privilege grants (note: authenticated users can ONLY SELECT ai_daily_usage; updates go through SECURITY DEFINER RPC)
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM anon, PUBLIC;
GRANT SELECT, INSERT, UPDATE ON public.owner_workspaces, public.businesses, public.business_members,
    public.ai_agents, public.business_tasks, public.approval_requests,
    public.automation_rules, public.channel_configs, public.notifications TO authenticated;
GRANT SELECT, INSERT ON public.financial_records, public.audit_events, public.automation_logs TO authenticated;
GRANT SELECT, INSERT, UPDATE, DELETE ON public.authorized_telegram_chats TO authenticated;
GRANT SELECT ON public.ai_daily_usage, public.telegram_updates_dedup TO authenticated;
GRANT EXECUTE ON FUNCTION public.consume_ai_daily_quota(integer) TO authenticated;

-- Private encrypted backups bucket (owner folder isolation: <auth.uid()>/<filename>.bco)
INSERT INTO storage.buckets (id, name, public)
VALUES ('encrypted-backups', 'encrypted-backups', false)
ON CONFLICT (id) DO UPDATE SET public = false;

DROP POLICY IF EXISTS "Owner read own encrypted backups" ON storage.objects;
CREATE POLICY "Owner read own encrypted backups"
    ON storage.objects FOR SELECT TO authenticated
    USING (bucket_id = 'encrypted-backups' AND (storage.foldername(name))[1] = auth.uid()::text);

DROP POLICY IF EXISTS "Owner upload own encrypted backups" ON storage.objects;
CREATE POLICY "Owner upload own encrypted backups"
    ON storage.objects FOR INSERT TO authenticated
    WITH CHECK (
        bucket_id = 'encrypted-backups'
        AND (storage.foldername(name))[1] = auth.uid()::text
        AND name LIKE '%.bco'
    );

DROP POLICY IF EXISTS "Owner update own encrypted backups" ON storage.objects;
CREATE POLICY "Owner update own encrypted backups"
    ON storage.objects FOR UPDATE TO authenticated
    USING (bucket_id = 'encrypted-backups' AND (storage.foldername(name))[1] = auth.uid()::text)
    WITH CHECK (bucket_id = 'encrypted-backups' AND (storage.foldername(name))[1] = auth.uid()::text AND name LIKE '%.bco');

DROP POLICY IF EXISTS "Owner delete own encrypted backups" ON storage.objects;
CREATE POLICY "Owner delete own encrypted backups"
    ON storage.objects FOR DELETE TO authenticated
    USING (bucket_id = 'encrypted-backups' AND (storage.foldername(name))[1] = auth.uid()::text);

COMMIT;
