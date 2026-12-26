import { test, expect } from '@playwright/test';
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

const BASE_URL = 'http://localhost:8080';
const ADMIN_ID = '50e05d11-32c5-4c09-a793-cf30d1f1e305';

function loadEnv(): Record<string, string | undefined> {
  const result: Record<string, string | undefined> = { ...process.env };
  const envPath = path.resolve(__dirname, '..', '.env');
  if (!fs.existsSync(envPath)) {
    return result;
  }
  const lines = fs.readFileSync(envPath, 'utf-8').split(/\r?\n/);
  for (const raw of lines) {
    const line = raw.trim();
    if (!line || line.startsWith('#')) continue;
    const idx = line.indexOf('=');
    if (idx > 0) {
      const key = line.slice(0, idx);
      if (result[key] === undefined) {
        result[key] = line.slice(idx + 1);
      }
    }
  }
  return result;
}

function mintJwt(userId: string, role: string, secretBase64: string): string {
  const nowSec = Math.floor(Date.now() / 1000);
  const header = Buffer.from(JSON.stringify({ alg: 'HS256', typ: 'JWT' })).toString('base64url');
  const payload = Buffer.from(
    JSON.stringify({
      sub: userId,
      role,
      type: 'access',
      iat: nowSec,
      exp: nowSec + 300,
    }),
  ).toString('base64url');
  const signingInput = `${header}.${payload}`;
  const key = Buffer.from(secretBase64.trim(), 'base64');
  const signature = crypto.createHmac('sha256', key).update(signingInput).digest('base64url');
  return `${signingInput}.${signature}`;
}

test.describe.serial('Backend IAM, Departments, Invites, SMTP & Audit', () => {
  let adminHeaders: Record<string, string>;

  test.beforeAll(() => {
    const env = loadEnv();
    test.skip(!env.JWT_SECRET?.trim(), 'Skipping backend IAM tests: JWT_SECRET is not set and .env file is missing');
    const token = mintJwt(ADMIN_ID, 'ADMIN', env.JWT_SECRET!);
    adminHeaders = {
      Authorization: `Bearer ${token}`,
      'Content-Type': 'application/json',
    };
  });

  test('actuator health is UP', async ({ request }) => {
    const res = await request.get(`${BASE_URL}/actuator/health`);
    expect(res.status()).toBe(200);
    const body = await res.json();
    expect(body.status).toBe('UP');
  });

  test('/api/auth/me returns ADMIN with all permissions enabled', async ({ request }) => {
    const res = await request.get(`${BASE_URL}/api/auth/me`, { headers: adminHeaders });
    expect(res.status()).toBe(200);
    const body = await res.json();
    expect(body.role).toBe('ADMIN');
    expect(body.permissions).toEqual({
      canCreateCase: true,
      canApprove: true,
      canViewAudit: true,
      canViewReports: true,
      canManageUsers: true,
      canManageRetention: true,
      canManageDepartments: true,
      globalReadAccess: true,
    });
  });

  test('IAM role permissions: ADMIN is locked and non-ADMIN roles can be toggled and audited', async ({ request }) => {
    const listRes = await request.get(`${BASE_URL}/api/roles/permissions`, { headers: adminHeaders });
    expect(listRes.status()).toBe(200);
    const roles = await listRes.json();
    expect(roles.length).toBe(6);

    const adminRole = roles.find((r: any) => r.role === 'ADMIN');
    expect(adminRole.locked).toBe(true);
    expect(adminRole.canManageUsers).toBe(true);

    // Attempt to modify locked ADMIN role -> 409 Conflict
    const lockRes = await request.put(`${BASE_URL}/api/roles/permissions/ADMIN`, {
      headers: adminHeaders,
      data: { canCreateCase: false },
    });
    expect(lockRes.status()).toBe(409);

    // Toggle PROSECUTOR canViewAudit on and then back off
    const enableRes = await request.put(`${BASE_URL}/api/roles/permissions/PROSECUTOR`, {
      headers: adminHeaders,
      data: { canViewAudit: true },
    });
    expect(enableRes.status()).toBe(200);
    expect((await enableRes.json()).canViewAudit).toBe(true);

    const disableRes = await request.put(`${BASE_URL}/api/roles/permissions/PROSECUTOR`, {
      headers: adminHeaders,
      data: { canViewAudit: false },
    });
    expect(disableRes.status()).toBe(200);
    expect((await disableRes.json()).canViewAudit).toBe(false);
  });

  test('Department create/delete, User invite (SMTP), department clear, remove invite & audit verification', async ({ request }) => {
    const suffix = Date.now();
    const deptName = `PW Test Dept ${suffix}`;

    // 1. Create department
    const createDeptRes = await request.post(`${BASE_URL}/api/departments`, {
      headers: adminHeaders,
      data: { name: deptName },
    });
    expect(createDeptRes.status()).toBe(201);
    const dept = await createDeptRes.json();
    expect(dept.name).toBe(deptName);

    // 2. Invite user into that department (exercises Gmail SMTP)
    const inviteEmail = `pw.test.${suffix}@example.com`;
    const inviteRes = await request.post(`${BASE_URL}/api/users/invite`, {
      headers: adminHeaders,
      data: {
        email: inviteEmail,
        fullName: 'Playwright Test Invite',
        role: 'PROSECUTOR',
        departmentId: dept.id,
        badgeId: `PW-${suffix}`,
      },
    });
    expect(inviteRes.status()).toBe(201);
    const invitedUser = await inviteRes.json();
    expect(invitedUser.status).toBe('INVITED');
    expect(invitedUser.departmentId).toBe(dept.id);

    // 3. Clear user's department
    const clearDeptRes = await request.patch(`${BASE_URL}/api/users/${invitedUser.id}`, {
      headers: adminHeaders,
      data: { clearDepartment: true },
    });
    expect(clearDeptRes.status()).toBe(200);
    const clearedUser = await clearDeptRes.json();
    expect(clearedUser.departmentId).toBeNull();
    expect(clearedUser.department).toBeNull();

    // 4. Remove invite
    const removeInviteRes = await request.delete(`${BASE_URL}/api/users/${invitedUser.id}/invite`, {
      headers: adminHeaders,
    });
    expect(removeInviteRes.status()).toBe(204);

    // 5. Attempting to remove invite on active ADMIN fails with 409
    const removeActiveRes = await request.delete(`${BASE_URL}/api/users/${ADMIN_ID}/invite`, {
      headers: adminHeaders,
    });
    expect(removeActiveRes.status()).toBe(409);

    // 6. Delete department
    const deleteDeptRes = await request.delete(`${BASE_URL}/api/departments/${dept.id}`, {
      headers: adminHeaders,
    });
    expect(deleteDeptRes.status()).toBe(204);

    // 7. Verify audit log entries & chain integrity
    const auditRes = await request.get(`${BASE_URL}/api/audit?size=30`, {
      headers: adminHeaders,
    });
    expect(auditRes.status()).toBe(200);
    const auditBody = await auditRes.json();
    const actions = new Set((auditBody.content ?? []).map((e: any) => e.action));
    expect(actions.has('DEPARTMENT_CREATED')).toBe(true);
    expect(actions.has('USER_INVITED')).toBe(true);
    expect(actions.has('USER_UPDATED')).toBe(true);
    expect(actions.has('USER_INVITE_REVOKED')).toBe(true);
    expect(actions.has('DEPARTMENT_DELETED')).toBe(true);
    expect(actions.has('ROLE_PERMISSIONS_UPDATED')).toBe(true);

    const verifyRes = await request.get(`${BASE_URL}/api/audit/verify`, {
      headers: adminHeaders,
    });
    expect(verifyRes.status()).toBe(200);
    const verifyBody = await verifyRes.json();
    expect(verifyBody.valid ?? verifyBody.isValid).toBe(true);
  });

  test('Forgot password endpoint returns 204', async ({ request }) => {
    const res = await request.post(`${BASE_URL}/api/auth/forgot-password`, {
      data: { email: 'nonexistent.pw.test@example.com' },
    });
    expect(res.status()).toBe(204);
  });
});
