import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { createMemoryRouter, RouterProvider } from 'react-router-dom'
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { AppProviders } from '../../app/AppProviders.jsx'
import { appRoutes } from '../../app/router.jsx'
import { queryClient } from '../../app/queryClient.js'
import { MOCK_IDS } from '../../mocks/data.js'
import { resetMockState } from '../../mocks/handlers.js'
import { server } from '../../mocks/server.js'
import { saveSession } from '../../lib/session.js'

const DOC_ID = MOCK_IDS.DOCUMENTS.fir
const REAL_VERSION_ID = '11111111-aaaa-4aaa-8aaa-000000000101'

function signIn(userId) {
  saveSession({
    token: `mock-token-${userId}`,
    expiresAt: new Date(Date.now() + 3600_000).toISOString(),
  })
}

function renderDocumentDetail(docId = DOC_ID) {
  const router = createMemoryRouter(appRoutes, { initialEntries: [`/documents/${docId}`] })
  return render(
    <AppProviders>
      <RouterProvider router={router} />
    </AppProviders>,
  )
}

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
beforeEach(() => resetMockState())
afterEach(() => {
  server.resetHandlers()
  queryClient.clear()
})
afterAll(() => server.close())

describe('DocumentDetailPage', () => {
  it('calls POST /documents/{id}/versions/{versionId}/verify with the real currentVersion.id', async () => {
    const user = userEvent.setup()
    let calledVersionId = null

    server.use(
      http.post('/api/documents/:id/versions/:versionId/verify', ({ params }) => {
        calledVersionId = params.versionId
        return HttpResponse.json({
          valid: true,
          encryptionValid: true,
          expectedSha256: 'a'.repeat(64),
          actualSha256: 'a'.repeat(64),
          checkedAt: '2026-12-25T10:00:00Z',
        })
      }),
    )

    signIn(MOCK_IDS.USERS.admin)
    renderDocumentDetail()

    await screen.findByRole('heading', { name: 'FIR-2026-0148' })

    const verifyButtons = screen.getAllByRole('button', { name: 'Verify again' })
    expect(verifyButtons[0]).toBeEnabled()
    await user.click(verifyButtons[0])

    await waitFor(() => expect(calledVersionId).toBe(REAL_VERSION_ID))
    expect(calledVersionId).not.toBe('undefined')
    await screen.findByText('Integrity verified')
  })

  it('disables Download, Verify again, and Share buttons when currentVersion.id is missing', async () => {
    server.use(
      http.get('/api/documents/:id', () =>
        HttpResponse.json({
          id: DOC_ID,
          caseId: MOCK_IDS.CASES.vendor,
          caseNumber: 'CASE-2026-0148',
          docType: 'FIR',
          title: 'FIR-2026-0148',
          classification: 'CONFIDENTIAL',
          tags: ['fir'],
          approvalStatus: 'APPROVED',
          currentVersion: null,
          retentionPolicy: null,
          activeLegalHold: null,
          createdBy: { id: MOCK_IDS.USERS.officer, fullName: 'Officer' },
          createdAt: '2026-11-12T09:10:00Z',
          updatedAt: '2026-11-12T09:10:00Z',
          permissions: {
            canView: true,
            canDownload: true,
            canComment: true,
            canUploadVersion: true,
            canEditMetadata: true,
            canSign: true,
            canManageShares: true,
            canRequestApproval: true,
          },
        }),
      ),
    )

    signIn(MOCK_IDS.USERS.admin)
    renderDocumentDetail()

    await screen.findByRole('heading', { name: 'FIR-2026-0148' })

    expect(screen.getByRole('button', { name: 'Download' })).toBeDisabled()
    for (const btn of screen.getAllByRole('button', { name: 'Verify again' })) {
      expect(btn).toBeDisabled()
    }
    expect(screen.getByRole('button', { name: 'Share' })).toBeDisabled()
  })

  it('shows safe message for hash mismatch and encryption authentication failure', async () => {
    const user = userEvent.setup()
    signIn(MOCK_IDS.USERS.admin)
    renderDocumentDetail()
    await screen.findByRole('heading', { name: 'FIR-2026-0148' })

    server.use(
      http.post('/api/documents/:id/versions/:versionId/verify', () =>
        HttpResponse.json({
          valid: false,
          encryptionValid: true,
          expectedSha256: 'a'.repeat(64),
          actualSha256: 'b'.repeat(64),
          checkedAt: '2026-12-25T10:00:00Z',
        }),
      ),
    )

    await user.click(screen.getAllByRole('button', { name: 'Verify again' })[0])
    await screen.findByText(/Hash mismatch/i)

    server.use(
      http.post('/api/documents/:id/versions/:versionId/verify', () =>
        HttpResponse.json({
          valid: false,
          encryptionValid: false,
          expectedSha256: 'a'.repeat(64),
          actualSha256: null,
          checkedAt: '2026-12-25T10:00:00Z',
        }),
      ),
    )

    await user.click(screen.getAllByRole('button', { name: 'Verify again' })[0])
    await screen.findByText(/failed its authentication check/i)
  })

  it.each([
    ['STORAGE_OBJECT_NOT_FOUND', 404, 'could not be found in storage'],
    ['STORAGE_UNAVAILABLE', 503, 'temporarily unavailable'],
    ['LEGACY_UNENCRYPTED_FILE', 422, 'legacy unencrypted file'],
  ])(
    'shows safe message with requestId and never raw server text for %s',
    async (code, status, expectedText) => {
      const user = userEvent.setup()
      const rawServerSecret = 'INTERNAL_STACK_TRACE_DO_NOT_LEAK'

      server.use(
        http.post('/api/documents/:id/versions/:versionId/verify', () =>
          HttpResponse.json(
            {
              timestamp: '2026-12-25T10:00:00Z',
              status,
              error: 'Error',
              message: rawServerSecret,
              path: `/api/documents/${DOC_ID}/versions/${REAL_VERSION_ID}/verify`,
              code,
              requestId: 'req-abc-123',
            },
            { status },
          ),
        ),
      )

      signIn(MOCK_IDS.USERS.admin)
      renderDocumentDetail()
      await screen.findByRole('heading', { name: 'FIR-2026-0148' })

      await user.click(screen.getAllByRole('button', { name: 'Verify again' })[0])

      const alert = await screen.findByRole('alert')
      expect(alert).toHaveTextContent(new RegExp(expectedText, 'i'))
      expect(alert).toHaveTextContent(/Support reference: req-abc-123/)
      expect(alert).not.toHaveTextContent(new RegExp(rawServerSecret))
    },
  )

  it('renders paged comments from PageResponse without crashing', async () => {
    server.use(
      http.get('/api/documents/:id/comments', () =>
        HttpResponse.json({
          content: [
            {
              id: 'aaaaaaaa-bbbb-4ccc-8ddd-000000000001',
              documentId: DOC_ID,
              body: 'Reviewed and cleared for filing.',
              author: { id: MOCK_IDS.USERS.admin, fullName: 'A. Sharma' },
              createdAt: '2026-12-25T09:30:00Z',
            },
          ],
          page: 0,
          size: 20,
          totalElements: 1,
          totalPages: 1,
        }),
      ),
    )

    signIn(MOCK_IDS.USERS.admin)
    renderDocumentDetail()

    await screen.findByRole('heading', { name: 'FIR-2026-0148' })
    await screen.findByText('Reviewed and cleared for filing.')
    expect(screen.getByText(/A\. Sharma/)).toBeInTheDocument()
  })
})
