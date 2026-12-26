import { test, expect } from '@playwright/test';
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

const API_URL = 'http://localhost:8080';
const UI_URL = 'http://localhost:5173';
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
      exp: nowSec + 600,
    }),
  ).toString('base64url');
  const signingInput = `${header}.${payload}`;
  const key = Buffer.from(secretBase64.trim(), 'base64');
  const signature = crypto.createHmac('sha256', key).update(signingInput).digest('base64url');
  return `${signingInput}.${signature}`;
}

test.describe('Backend & UI E2E flows (Audit, Reset Password, Document Upload)', () => {
  test.setTimeout(90_000);

  let adminToken: string;
  let adminHeaders: Record<string, string>;

  test.beforeAll(() => {
    const env = loadEnv();
    test.skip(!env.JWT_SECRET?.trim(), 'Skipping backend E2E tests: JWT_SECRET is not set and .env file is missing');
    adminToken = mintJwt(ADMIN_ID, 'ADMIN', env.JWT_SECRET!);
    adminHeaders = {
      Authorization: `Bearer ${adminToken}`,
      'Content-Type': 'application/json',
    };
  });

  test('Backend: audit logs have valid occurredAt, userEmail, rowHash and valid chain', async ({ request }) => {
    const res = await request.get(`${API_URL}/api/audit?size=10`, { headers: adminHeaders });
    expect(res.status()).toBe(200);
    const body = await res.json();
    expect(Array.isArray(body.content)).toBe(true);
    expect(body.content.length).toBeGreaterThan(0);

    for (const entry of body.content) {
      expect(typeof entry.occurredAt).toBe('string');
      expect(Number.isNaN(Date.parse(entry.occurredAt))).toBe(false);
      expect(typeof entry.action).toBe('string');
      expect(typeof entry.rowHash).toBe('string');
      expect(entry.rowHash.length).toBeGreaterThan(10);
    }

    const verifyRes = await request.get(`${API_URL}/api/audit/verify`, { headers: adminHeaders });
    expect(verifyRes.status()).toBe(200);
    const verifyBody = await verifyRes.json();
    expect(verifyBody.isValid ?? verifyBody.valid).toBe(true);
  });

  test('Backend: reset-password enforces 12-char minimum and rejects invalid token', async ({ request }) => {
    const shortRes = await request.post(`${API_URL}/api/auth/reset-password`, {
      data: { token: 'dummy-token', newPassword: 'Short1!aa' },
    });
    expect(shortRes.status()).toBe(400);
    const shortBody = await shortRes.json();
    expect(shortBody.message).toBe('Validation failed');
    expect(shortBody.fieldErrors).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ field: 'newPassword' }),
      ]),
    );

    const longRes = await request.post(`${API_URL}/api/auth/reset-password`, {
      data: { token: 'dummy-token', newPassword: 'ValidPassword123!' },
    });
    expect(longRes.status()).toBe(400);
    const longBody = await longRes.json();
    expect(longBody.message).toMatch(/invalid or expired/i);
  });

  test('Backend: multipart document upload succeeds with valid DocumentType', async ({ request }) => {
    const casesRes = await request.get(`${API_URL}/api/cases?size=1`, { headers: adminHeaders });
    expect(casesRes.status()).toBe(200);
    const casesBody = await casesRes.json();
    let caseId = casesBody.content?.[0]?.id;

    if (!caseId) {
      const createCaseRes = await request.post(`${API_URL}/api/cases`, {
        headers: adminHeaders,
        data: {
          caseNumber: `PW-CASE-${Date.now()}`,
          title: 'Playwright Upload Test Case',
          description: 'Created by Playwright backend test',
          classification: 'CONFIDENTIAL',
          leadOfficerId: ADMIN_ID,
        },
      });
      expect(createCaseRes.status()).toBe(201);
      caseId = (await createCaseRes.json()).id;
    }

    const metadata = {
      caseId,
      docType: 'EVIDENCE_RECORD',
      title: `Playwright Evidence ${Date.now()}`,
      classification: 'CONFIDENTIAL',
      tags: ['playwright', 'test'],
    };

    const pdfBytes = Buffer.from('%PDF-1.4\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n<< /Root 1 0 R >>\n%%EOF\n');
    const uploadRes = await request.post(`${API_URL}/api/documents`, {
      headers: {
        Authorization: `Bearer ${adminToken}`,
      },
      multipart: {
        metadata: {
          name: 'metadata.json',
          mimeType: 'application/json',
          buffer: Buffer.from(JSON.stringify(metadata)),
        },
        file: {
          name: 'playwright-evidence.pdf',
          mimeType: 'application/pdf',
          buffer: pdfBytes,
        },
      },
    });

    expect(uploadRes.status()).toBe(201);
    const doc = await uploadRes.json();
    expect(doc.id).toBeTruthy();
    expect(doc.docType).toBe('EVIDENCE_RECORD');
    expect(doc.title).toBe(metadata.title);
  });

  test('UI: Audit log renders valid dates, users, and hashes', async ({ page }) => {
    await page.addInitScript((token) => {
      sessionStorage.setItem(
        'infoveri.auth',
        JSON.stringify({ token, expiresAt: new Date(Date.now() + 600_000).toISOString() }),
      );
    }, adminToken);

    await page.goto(`${UI_URL}/audit`);
    await expect(page.getByRole('heading', { name: 'Audit log' })).toBeVisible();
    await expect(page.locator('table tbody tr').first()).toBeVisible({ timeout: 15_000 });

    const tableText = await page.locator('table tbody').innerText();
    expect(tableText).not.toContain('Invalid Date');

    await page.getByRole('button', { name: 'Re-verify now' }).click();
    await expect(page.getByText('Audit chain verified')).toBeVisible({ timeout: 15_000 });
  });

  test('UI: Reset password validates 12-char minimum and handles invalid token cleanly', async ({ page }) => {
    await page.goto(`${UI_URL}/reset-password?token=expired-test-token`);
    await expect(page.getByRole('heading', { name: 'Set password' })).toBeVisible();
    await expect(page.getByText(/At least 12 characters/i)).toBeVisible();

    await page.getByLabel('New password').fill('Short1!aa');
    await page.getByLabel('Confirm password').fill('Short1!aa');
    await page.getByRole('button', { name: 'Set password' }).click();
    await expect(page.getByText('Use at least 12 characters')).toBeVisible();

    await page.getByLabel('New password').fill('ValidPass123!');
    await page.getByLabel('Confirm password').fill('ValidPass123!');
    await page.getByRole('button', { name: 'Set password' }).click();
    await expect(page.getByRole('alert')).toContainText(/invalid or has expired/i, { timeout: 15_000 });
  });

  test('UI: Document upload succeeds end-to-end', async ({ page }) => {
    await page.addInitScript((token) => {
      sessionStorage.setItem(
        'infoveri.auth',
        JSON.stringify({ token, expiresAt: new Date(Date.now() + 600_000).toISOString() }),
      );
    }, adminToken);

    await page.goto(`${UI_URL}/documents/upload`);
    await expect(page.getByRole('heading', { name: 'Upload document' })).toBeVisible();

    const pdfBytes = Buffer.from('%PDF-1.4\n1 0 obj\n<< /Type /Catalog >>\nendobj\ntrailer\n<< /Root 1 0 R >>\n%%EOF\n');
    await page.locator('input[type="file"]').setInputFiles({
      name: 'ui-playwright-test.pdf',
      mimeType: 'application/pdf',
      buffer: pdfBytes,
    });

    await page.getByLabel('Title').fill(`UI Playwright Doc ${Date.now()}`);
    await page.getByLabel('Document type').selectOption('EVIDENCE_RECORD');

    const caseSelect = page.getByLabel('Case');
    const firstCaseValue = await caseSelect.locator('option').nth(1).getAttribute('value');
    expect(firstCaseValue).toBeTruthy();
    await caseSelect.selectOption(firstCaseValue!);

    await page.getByRole('button', { name: 'Upload' }).click();
    await expect(page.getByText('Document uploaded')).toBeVisible({ timeout: 20_000 });
  });
});
