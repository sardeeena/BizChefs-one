-- BizChefs One — Owner/Business Scope Trigger Reconciliation (005)
-- Reconciles live trigger coverage with the hardened repository contract.
BEGIN;

CREATE OR REPLACE FUNCTION public.enforce_owner_and_business_integrity()
RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, public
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
            RAISE EXCEPTION 'Referenced agent % is outside owner/business scope', NEW.agent_id;
        END IF;
    ELSIF TG_TABLE_NAME = 'business_tasks' AND NEW.assigned_agent_id IS NOT NULL THEN
        IF NOT EXISTS (
            SELECT 1 FROM public.ai_agents a
            WHERE a.id = NEW.assigned_agent_id
              AND a.owner_id = NEW.owner_id
              AND (a.business_id IS NULL OR a.business_id = NEW.business_id)
        ) THEN
            RAISE EXCEPTION 'Assigned agent % is outside owner/business scope', NEW.assigned_agent_id;
        END IF;
    ELSIF TG_TABLE_NAME = 'automation_logs' THEN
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

DROP TRIGGER IF EXISTS trg_automation_rules_owner_guard ON public.automation_rules;
CREATE TRIGGER trg_automation_rules_owner_guard
BEFORE INSERT OR UPDATE ON public.automation_rules
FOR EACH ROW EXECUTE FUNCTION public.enforce_owner_and_business_integrity();

DROP TRIGGER IF EXISTS trg_automation_logs_owner_guard ON public.automation_logs;
CREATE TRIGGER trg_automation_logs_owner_guard
BEFORE INSERT ON public.automation_logs
FOR EACH ROW EXECUTE FUNCTION public.enforce_owner_and_business_integrity();

DROP TRIGGER IF EXISTS trg_notifications_owner_guard ON public.notifications;
CREATE TRIGGER trg_notifications_owner_guard
BEFORE INSERT OR UPDATE ON public.notifications
FOR EACH ROW EXECUTE FUNCTION public.enforce_owner_and_business_integrity();

DROP TRIGGER IF EXISTS trg_channel_configs_owner_guard ON public.channel_configs;
CREATE TRIGGER trg_channel_configs_owner_guard
BEFORE INSERT OR UPDATE ON public.channel_configs
FOR EACH ROW EXECUTE FUNCTION public.enforce_owner_and_business_integrity();

COMMIT;
