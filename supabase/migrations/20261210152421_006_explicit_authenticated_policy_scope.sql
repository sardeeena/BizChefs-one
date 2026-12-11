-- BizChefs One — Explicit Authenticated RLS Policy Scope (006)
-- Rewrites legacy TO public policies to TO authenticated while preserving
-- their exact USING/WITH CHECK expressions and command semantics.
BEGIN;

DO $$
DECLARE
    p record;
    using_clause text;
    check_clause text;
BEGIN
    FOR p IN
        SELECT *
        FROM pg_policies
        WHERE schemaname = 'public'
          AND roles = ARRAY['public']::name[]
    LOOP
        using_clause := CASE
            WHEN p.qual IS NULL THEN ''
            ELSE format(' USING (%s)', p.qual)
        END;
        check_clause := CASE
            WHEN p.with_check IS NULL THEN ''
            ELSE format(' WITH CHECK (%s)', p.with_check)
        END;

        EXECUTE format('DROP POLICY %I ON %I.%I', p.policyname, p.schemaname, p.tablename);
        EXECUTE format(
            'CREATE POLICY %I ON %I.%I AS %s FOR %s TO authenticated%s%s',
            p.policyname, p.schemaname, p.tablename,
            p.permissive, p.cmd, using_clause, check_clause
        );
    END LOOP;
END;
$$;

COMMIT;
