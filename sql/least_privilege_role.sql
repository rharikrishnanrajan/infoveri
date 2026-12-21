-- ===================================================================
-- Infoveri Least-Privilege Application Database Role (`infoveri_app`)
-- ===================================================================
-- DO NOT RUN AUTOMATICALLY. Review and execute in Supabase SQL Editor.
-- Replaces the high-privilege `postgres` role for runtime backend
-- connections.
--
-- Prerequisites:
--   1. Generate a strong random password for `infoveri_app`.
--   2. Update DB_USERNAME=infoveri_app and DB_PASSWORD=<new-password>
--      in `.env` and re-run `deploy/scripts/create-secrets.ps1` (.sh).
-- ===================================================================

BEGIN;

-- 1. Create role (replace CHANGE_ME_STRONG_PASSWORD before running)
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'infoveri_app') THEN
        CREATE ROLE infoveri_app WITH LOGIN PASSWORD 'CHANGE_ME_STRONG_PASSWORD' NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
    END IF;
END
$$;

-- 2. Schema usage (no CREATE on public)
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO infoveri_app;

-- 3. Standard read/write tables
GRANT SELECT, INSERT, UPDATE, DELETE ON
    public.departments,
    public.users,
    public.password_reset_tokens,
    public.cases,
    public.case_members,
    public.documents,
    public.document_shares,
    public.document_comments,
    public.approvals,
    public.legal_holds,
    public.retention_policies,
    public.notifications
TO infoveri_app;

-- 4. Append-only / immutable tables:
--    - audit_log: SELECT + INSERT only (never UPDATE or DELETE)
--    - document_versions: SELECT + INSERT + UPDATE (signature fields only;
--      triggers protect content/hash columns, and DELETE is denied)
GRANT SELECT, INSERT ON public.audit_log TO infoveri_app;
GRANT SELECT, INSERT, UPDATE ON public.document_versions TO infoveri_app;

-- 5. Sequences (for audit_log bigserial id, etc.)
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO infoveri_app;

-- 6. Database functions required by the application
GRANT EXECUTE ON FUNCTION public.verify_audit_chain() TO infoveri_app;

COMMIT;

-- ===================================================================
-- Verification (run as postgres after switching DB_USERNAME):
--   SET ROLE infoveri_app;
--   SELECT is_valid, first_broken_id FROM public.verify_audit_chain();
--   -- Should FAIL with permission denied:
--   DELETE FROM public.audit_log WHERE id = 1;
--   RESET ROLE;
-- ===================================================================

-- ===================================================================
-- Rollback:
--   1. Revert DB_USERNAME=postgres and DB_PASSWORD in .env / K8s Secret.
--   2. Optionally drop the role:
--      REVOKE ALL PRIVILEGES ON ALL TABLES IN SCHEMA public FROM infoveri_app;
--      REVOKE ALL PRIVILEGES ON ALL SEQUENCES IN SCHEMA public FROM infoveri_app;
--      REVOKE EXECUTE ON FUNCTION public.verify_audit_chain() FROM infoveri_app;
--      REVOKE USAGE ON SCHEMA public FROM infoveri_app;
--      DROP ROLE IF EXISTS infoveri_app;
-- ===================================================================
