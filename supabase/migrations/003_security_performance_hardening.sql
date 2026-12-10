-- BizChefs One — Security & Performance Hardening Migration (003)
-- Idempotent migration aligning RLS initPlan performance, function search_path safety,
-- missing FK indexes, and complete cross-table owner integrity triggers.

BEGIN;

-- 1. Harden trigger functions with explicit search_path and complete child/parent checks
CREATE OR REPLACE FUNCTION public.prevent_append_only_mutation()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = public, pg_temp
AS $$
BEGIN
    RAISE EXCEPTION 'Table % is append-only; UPDATE and DELETE are prohibited.', TG_TABLE_NAME;
END;
$$;

CREATE OR REPLACE FUNCTION public.enforce_owner_and_business_integrity()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = public, pg_temp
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
    ELSIF TG_TABLE_NAME IN ('ai_agents', 'business_tasks', 'approval_requests', 'audit_events', 'automation_rules', 'automation_logs', 'notifications') THEN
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
            WHERE a.id = NEW.agent_id
              AND a.owner_id = NEW.owner_id
              AND (a.business_id IS NULL OR a.business_id = NEW.business_id)
        ) THEN
            RAISE EXCEPTION 'Referenced agent % is outside owner/business scope %', NEW.agent_id, NEW.business_id;
        END IF;
    END IF;

    IF TG_TABLE_NAME = 'automation_logs' THEN
        IF NOT EXISTS (
            SELECT 1 FROM public.automation_rules r
            WHERE r.id = NEW.rule_id
              AND r.owner_id = NEW.owner_id
              AND r.business_id IS NOT DISTINCT FROM NEW.business_id
        ) THEN
            RAISE EXCEPTION 'Referenced automation rule % is outside owner/business scope', NEW.rule_id;
        END IF;
    END IF;

    RETURN NEW;
END;
$$;

-- Attach missing integrity triggers for automation_rules, automation_logs, notifications, and channel_configs
DROP TRIGGER IF EXISTS trg_automation_rules_owner_guard ON public.automation_rules;
CREATE TRIGGER trg_automation_rules_owner_guard BEFORE INSERT OR UPDATE ON public.automation_rules
    FOR EACH ROW EXECUTE FUNCTION public.enforce_owner_and_business_integrity();

DROP TRIGGER IF EXISTS trg_automation_logs_owner_guard ON public.automation_logs;
CREATE TRIGGER trg_automation_logs_owner_guard BEFORE INSERT ON public.automation_logs
    FOR EACH ROW EXECUTE FUNCTION public.enforce_owner_and_business_integrity();

DROP TRIGGER IF EXISTS trg_notifications_owner_guard ON public.notifications;
CREATE TRIGGER trg_notifications_owner_guard BEFORE INSERT OR UPDATE ON public.notifications
    FOR EACH ROW EXECUTE FUNCTION public.enforce_owner_and_business_integrity();

DROP TRIGGER IF EXISTS trg_channel_configs_owner_guard ON public.channel_configs;
CREATE TRIGGER trg_channel_configs_owner_guard BEFORE UPDATE ON public.channel_configs
    FOR EACH ROW EXECUTE FUNCTION public.enforce_owner_and_business_integrity();

-- 2. Missing foreign-key & query performance indexes
CREATE INDEX IF NOT EXISTS idx_business_tasks_assigned_agent
    ON public.business_tasks(assigned_agent_id);
CREATE INDEX IF NOT EXISTS idx_approval_requests_business_id
    ON public.approval_requests(business_id);
CREATE INDEX IF NOT EXISTS idx_approval_requests_agent_id
    ON public.approval_requests(agent_id);
CREATE INDEX IF NOT EXISTS idx_audit_events_business_id
    ON public.audit_events(business_id);
CREATE INDEX IF NOT EXISTS idx_automation_logs_rule_id
    ON public.automation_logs(rule_id, timestamp DESC);
CREATE INDEX IF NOT EXISTS idx_automation_logs_business_id
    ON public.automation_logs(business_id);
CREATE INDEX IF NOT EXISTS idx_notifications_business_id
    ON public.notifications(business_id);

-- 3. Optimize RLS policies with initPlan (select auth.uid()) and explicit TO authenticated scope
REVOKE ALL ON ALL TABLES IN SCHEMA public FROM anon, PUBLIC;

DROP POLICY IF EXISTS owner_workspaces_isolation ON public.owner_workspaces;
CREATE POLICY owner_workspaces_isolation ON public.owner_workspaces
    FOR ALL TO authenticated
    USING ((select auth.uid()) = owner_id)
    WITH CHECK ((select auth.uid()) = owner_id);

DROP POLICY IF EXISTS businesses_isolation ON public.businesses;
CREATE POLICY businesses_isolation ON public.businesses
    FOR ALL TO authenticated
    USING ((select auth.uid()) = owner_id)
    WITH CHECK ((select auth.uid()) = owner_id);

DROP POLICY IF EXISTS business_members_isolation ON public.business_members;
CREATE POLICY business_members_isolation ON public.business_members
    FOR ALL TO authenticated
    USING ((select auth.uid()) = owner_id)
    WITH CHECK ((select auth.uid()) = owner_id);

DROP POLICY IF EXISTS ai_agents_isolation ON public.ai_agents;
CREATE POLICY ai_agents_isolation ON public.ai_agents
    FOR ALL TO authenticated
    USING ((select auth.uid()) = owner_id)
    WITH CHECK ((select auth.uid()) = owner_id);

DROP POLICY IF EXISTS business_tasks_isolation ON public.business_tasks;
CREATE POLICY business_tasks_isolation ON public.business_tasks
    FOR ALL TO authenticated
    USING ((select auth.uid()) = owner_id)
    WITH CHECK ((select auth.uid()) = owner_id);

DROP POLICY IF EXISTS approval_requests_isolation ON public.approval_requests;
CREATE POLICY approval_requests_isolation ON public.approval_requests
    FOR ALL TO authenticated
    USING ((select auth.uid()) = owner_id)
    WITH CHECK ((select auth.uid()) = owner_id);

DROP POLICY IF EXISTS financial_records_select_insert ON public.financial_records;
CREATE POLICY financial_records_select_insert ON public.financial_records
    FOR SELECT TO authenticated
    USING ((select auth.uid()) = owner_id);
DROP POLICY IF EXISTS financial_records_insert_only ON public.financial_records;
CREATE POLICY financial_records_insert_only ON public.financial_records
    FOR INSERT TO authenticated
    WITH CHECK ((select auth.uid()) = owner_id);

DROP POLICY IF EXISTS audit_events_select_insert ON public.audit_events;
CREATE POLICY audit_events_select_insert ON public.audit_events
    FOR SELECT TO authenticated
    USING ((select auth.uid()) = owner_id);
DROP POLICY IF EXISTS audit_events_insert_only ON public.audit_events;
CREATE POLICY audit_events_insert_only ON public.audit_events
    FOR INSERT TO authenticated
    WITH CHECK ((select auth.uid()) = owner_id);

DROP POLICY IF EXISTS automation_rules_isolation ON public.automation_rules;
CREATE POLICY automation_rules_isolation ON public.automation_rules
    FOR ALL TO authenticated
    USING ((select auth.uid()) = owner_id)
    WITH CHECK ((select auth.uid()) = owner_id);

DROP POLICY IF EXISTS automation_logs_select_insert ON public.automation_logs;
CREATE POLICY automation_logs_select_insert ON public.automation_logs
    FOR SELECT TO authenticated
    USING ((select auth.uid()) = owner_id);
DROP POLICY IF EXISTS automation_logs_insert_only ON public.automation_logs;
CREATE POLICY automation_logs_insert_only ON public.automation_logs
    FOR INSERT TO authenticated
    WITH CHECK ((select auth.uid()) = owner_id);

DROP POLICY IF EXISTS channel_configs_isolation ON public.channel_configs;
CREATE POLICY channel_configs_isolation ON public.channel_configs
    FOR ALL TO authenticated
    USING ((select auth.uid()) = owner_id)
    WITH CHECK ((select auth.uid()) = owner_id);

DROP POLICY IF EXISTS notifications_isolation ON public.notifications;
CREATE POLICY notifications_isolation ON public.notifications
    FOR ALL TO authenticated
    USING ((select auth.uid()) = owner_id)
    WITH CHECK ((select auth.uid()) = owner_id);

DROP POLICY IF EXISTS authorized_telegram_chats_isolation ON public.authorized_telegram_chats;
CREATE POLICY authorized_telegram_chats_isolation ON public.authorized_telegram_chats
    FOR ALL TO authenticated
    USING ((select auth.uid()) = owner_id)
    WITH CHECK ((select auth.uid()) = owner_id);

DROP POLICY IF EXISTS telegram_updates_select_only ON public.telegram_updates_dedup;
CREATE POLICY telegram_updates_select_only ON public.telegram_updates_dedup
    FOR SELECT TO authenticated
    USING ((select auth.uid()) = owner_id);

DROP POLICY IF EXISTS "Owner read own encrypted backups" ON storage.objects;
CREATE POLICY "Owner read own encrypted backups"
    ON storage.objects FOR SELECT TO authenticated
    USING (bucket_id = 'encrypted-backups' AND (storage.foldername(name))[1] = (select auth.uid())::text);

DROP POLICY IF EXISTS "Owner upload own encrypted backups" ON storage.objects;
CREATE POLICY "Owner upload own encrypted backups"
    ON storage.objects FOR INSERT TO authenticated
    WITH CHECK (
        bucket_id = 'encrypted-backups'
        AND (storage.foldername(name))[1] = (select auth.uid())::text
        AND name LIKE '%.bco'
    );

DROP POLICY IF EXISTS "Owner update own encrypted backups" ON storage.objects;
CREATE POLICY "Owner update own encrypted backups"
    ON storage.objects FOR UPDATE TO authenticated
    USING (bucket_id = 'encrypted-backups' AND (storage.foldername(name))[1] = (select auth.uid())::text)
    WITH CHECK (bucket_id = 'encrypted-backups' AND (storage.foldername(name))[1] = (select auth.uid())::text AND name LIKE '%.bco');

DROP POLICY IF EXISTS "Owner delete own encrypted backups" ON storage.objects;
CREATE POLICY "Owner delete own encrypted backups"
    ON storage.objects FOR DELETE TO authenticated
    USING (bucket_id = 'encrypted-backups' AND (storage.foldername(name))[1] = (select auth.uid())::text);

COMMIT;
