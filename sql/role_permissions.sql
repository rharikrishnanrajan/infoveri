-- IAM Role Permissions matrix for Infoveri
-- ADMIN always has all permissions (enforced in application code and seeded here).

CREATE TABLE IF NOT EXISTS public.role_permissions (
    role VARCHAR(50) PRIMARY KEY,
    can_create_case BOOLEAN NOT NULL DEFAULT FALSE,
    can_approve BOOLEAN NOT NULL DEFAULT FALSE,
    can_view_audit BOOLEAN NOT NULL DEFAULT FALSE,
    can_view_reports BOOLEAN NOT NULL DEFAULT FALSE,
    can_manage_users BOOLEAN NOT NULL DEFAULT FALSE,
    can_manage_retention BOOLEAN NOT NULL DEFAULT FALSE,
    can_manage_departments BOOLEAN NOT NULL DEFAULT FALSE,
    global_read_access BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

INSERT INTO public.role_permissions (
    role,
    can_create_case,
    can_approve,
    can_view_audit,
    can_view_reports,
    can_manage_users,
    can_manage_retention,
    can_manage_departments,
    global_read_access
) VALUES
    ('ADMIN', TRUE, TRUE, TRUE, TRUE, TRUE, TRUE, TRUE, TRUE),
    ('INVESTIGATING_OFFICER', TRUE, FALSE, FALSE, FALSE, FALSE, FALSE, FALSE, FALSE),
    ('PROSECUTOR', TRUE, TRUE, FALSE, FALSE, FALSE, FALSE, FALSE, FALSE),
    ('COURT_CLERK', TRUE, TRUE, FALSE, FALSE, FALSE, FALSE, FALSE, FALSE),
    ('FORENSIC_ANALYST', TRUE, FALSE, FALSE, FALSE, FALSE, FALSE, FALSE, FALSE),
    ('AUDITOR', FALSE, FALSE, TRUE, TRUE, FALSE, FALSE, FALSE, TRUE)
ON CONFLICT (role) DO NOTHING;
