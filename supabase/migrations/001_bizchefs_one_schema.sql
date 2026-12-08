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
    created_at bigint NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_businesses_owner ON public.businesses(owner_id);

-- 3. Business Members
CREATE TABLE IF NOT EXISTS public.business_members (
    id text PRIMARY KEY,
    owner_id uuid NOT NULL DEFAULT auth.uid() REFERENCES auth.users(id) ON DELETE RESTRICT,
    business_id text NOT NULL REFERENCES public.businesses(id) ON DELETE RESTRICT,
    full_name text NOT NULL,
    email text NOT NULL DEFAULT '',
    role text NOT NULL CHECK (role IN ('OWNER', 'MANAGER', 'OPERATOR', 'VIEWER')),
    can_approve_agent_actions boolean NOT NULL DEFAULT false,
    added_at bigint NOT NULL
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
    created_at bigint NOT NULL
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
    created_at bigint NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_business_tasks_owner ON public.business_tasks(owner_id, business_id);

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
    execution_outcome text NULL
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

-- 9. Daily AI Free-Tier Usage Tracking (Server-side rate & quota enforcement)
CREATE TABLE IF NOT EXISTS public.ai_daily_usage (
    owner_id uuid NOT NULL REFERENCES auth.users(id) ON DELETE RESTRICT,
    usage_day date NOT NULL DEFAULT CURRENT_DATE,
    request_count integer NOT NULL DEFAULT 0,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (owner_id, usage_day)
);

-- Immutability guards on financial_records and audit_events
CREATE OR REPLACE FUNCTION public.prevent_append_only_mutation()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'Table % is append-only; UPDATE and DELETE are prohibited.', TG_TABLE_NAME;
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

-- Enable Strict Row Level Security on every table
ALTER TABLE public.owner_workspaces ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.businesses ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.business_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ai_agents ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.business_tasks ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.approval_requests ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.financial_records ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.audit_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ai_daily_usage ENABLE ROW LEVEL SECURITY;

-- Owner-only policies (auth.uid() = owner_id)
CREATE POLICY owner_workspaces_isolation ON public.owner_workspaces
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

CREATE POLICY businesses_isolation ON public.businesses
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

CREATE POLICY business_members_isolation ON public.business_members
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

CREATE POLICY ai_agents_isolation ON public.ai_agents
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

CREATE POLICY business_tasks_isolation ON public.business_tasks
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

CREATE POLICY approval_requests_isolation ON public.approval_requests
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

CREATE POLICY financial_records_select_insert ON public.financial_records
    FOR SELECT USING (auth.uid() = owner_id);
CREATE POLICY financial_records_insert_only ON public.financial_records
    FOR INSERT WITH CHECK (auth.uid() = owner_id);

CREATE POLICY audit_events_select_insert ON public.audit_events
    FOR SELECT USING (auth.uid() = owner_id);
CREATE POLICY audit_events_insert_only ON public.audit_events
    FOR INSERT WITH CHECK (auth.uid() = owner_id);

CREATE POLICY ai_daily_usage_isolation ON public.ai_daily_usage
    USING (auth.uid() = owner_id) WITH CHECK (auth.uid() = owner_id);

-- Explicit least-privilege grants
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM anon, PUBLIC;
GRANT SELECT, INSERT, UPDATE ON public.owner_workspaces, public.businesses, public.business_members,
    public.ai_agents, public.business_tasks, public.approval_requests, public.ai_daily_usage TO authenticated;
GRANT SELECT, INSERT ON public.financial_records, public.audit_events TO authenticated;

-- Private encrypted backups bucket (owner folder isolation: <auth.uid()>/filename.bco)
INSERT INTO storage.buckets (id, name, public)
VALUES ('encrypted-backups', 'encrypted-backups', false)
ON CONFLICT (id) DO NOTHING;

CREATE POLICY "Owner read own encrypted backups"
    ON storage.objects FOR SELECT TO authenticated
    USING (bucket_id = 'encrypted-backups' AND (storage.foldername(name))[1] = auth.uid()::text);

CREATE POLICY "Owner upload own encrypted backups"
    ON storage.objects FOR INSERT TO authenticated
    WITH CHECK (bucket_id = 'encrypted-backups' AND (storage.foldername(name))[1] = auth.uid()::text);

CREATE POLICY "Owner delete own encrypted backups"
    ON storage.objects FOR DELETE TO authenticated
    USING (bucket_id = 'encrypted-backups' AND (storage.foldername(name))[1] = auth.uid()::text);

COMMIT;
