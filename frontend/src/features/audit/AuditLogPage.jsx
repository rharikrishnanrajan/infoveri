import { useState } from 'react'
import { useQuery, useMutation } from '@tanstack/react-query'
import { ShieldCheck, RefreshCw, AlertTriangle, Search } from 'lucide-react'
import { listAudit, verifyAudit } from '../../api/audit.js'
import { PageHeader } from '../../components/PageHeader.jsx'
import { Card } from '../../components/Card.jsx'
import { Button } from '../../components/Button.jsx'
import { Input } from '../../components/Input.jsx'
import { Select } from '../../components/Select.jsx'
import { EmptyState } from '../../components/EmptyState.jsx'
import { HashText } from '../../components/HashText.jsx'
import { formatDateTime } from '../../lib/formatters.js'

const ACTIONS = [
  'LOGIN_SUCCESS',
  'LOGIN_FAILURE',
  'USER_INVITED',
  'USER_INVITE_RESENT',
  'USER_INVITE_REVOKED',
  'USER_REMOVED',
  'USER_UPDATED',
  'DEPARTMENT_CREATED',
  'DEPARTMENT_DELETED',
  'ROLE_PERMISSIONS_UPDATED',
  'CASE_CREATED',
  'DOCUMENT_CREATED',
  'DOCUMENT_VERSION_UPLOADED',
  'DOCUMENT_DOWNLOADED',
  'DOCUMENT_SHARED',
  'APPROVAL_APPROVED',
  'APPROVAL_REJECTED',
  'LEGAL_HOLD_PLACED',
]

export default function AuditLogPage() {
  const [verifyResult, setVerifyResult] = useState(null)
  const [draftFilters, setDraftFilters] = useState({ userId: '', action: '', caseId: '', from: '', to: '' })
  const [filters, setFilters] = useState({ userId: '', action: '', caseId: '', from: '', to: '' })

  const { data: audit, isLoading, refetch } = useQuery({
    queryKey: ['audit', filters],
    queryFn: () => listAudit(filters).then((r) => r.content ?? []),
  })

  const verifyMutation = useMutation({
    mutationFn: () => verifyAudit(),
    onSuccess: (result) => {
      setVerifyResult(result)
      refetch()
    },
  })

  const handleVerify = () => {
    setVerifyResult(null)
    verifyMutation.mutate()
  }

  if (isLoading) {
    return (
      <div className="flex min-h-screen items-center justify-center">
        <div className="flex flex-col items-center gap-3">
          <div className="h-8 w-24 rounded-full bg-surface-hover animate-pulse" />
          <p className="text-small text-text-muted">Loading audit log…</p>
        </div>
      </div>
    )
  }

  return (
    <div className="flex min-h-screen flex-col">
      <PageHeader title="Audit log" subtitle="Append-only log. Each entry stores the hash of the one before it." />

      <div className="mx-auto w-full max-w-6xl px-4 py-6 md:px-10 md:py-8">
        {verifyResult?.isValid === false ? (
          <Card title="Audit chain broken" className="border border-danger">
            <div className="flex items-start gap-3">
              <AlertTriangle className="size-5 text-danger shrink-0" aria-hidden="true" />
              <div>
                <p className="text-body text-text font-medium">
                  Tampering detected at entry {verifyResult?.firstBrokenId ?? 'unknown'}.
                </p>
                <p className="text-small text-text-muted">The audit chain is no longer valid.</p>
              </div>
            </div>
          </Card>
        ) : verifyResult?.isValid === true ? (
          <Card title="Audit chain verified" className="border border-ok-bg">
            <div className="flex items-start gap-3">
              <ShieldCheck className="size-5 text-ok-fg shrink-0" aria-hidden="true" />
              <div>
                <p className="text-body text-text font-medium">No tampering detected.</p>
                <p className="text-small text-text-muted">Every entry is hash-chained to the one before it.</p>
              </div>
            </div>
            <Button variant="secondary" size="sm" onClick={handleVerify}>
              <RefreshCw className="size-4 mr-2" aria-hidden="true" />
              Re-verify now
            </Button>
          </Card>
        ) : (
          <Card>
            <div className="flex items-center justify-between">
              <p className="text-body text-text-muted">
                Verify the integrity of the audit chain. Each entry stores the hash of the previous entry.
              </p>
              <Button onClick={handleVerify} disabled={verifyMutation.isPending}>
                {verifyMutation.isPending ? 'Verifying…' : 'Re-verify now'}
              </Button>
            </div>
          </Card>
        )}

        <div className="mt-6 Card border border-border p-4">
          <div className="grid gap-3 md:grid-cols-4">
            <Input
              label="User"
              value={draftFilters.userId}
              onChange={(e) => setDraftFilters((p) => ({ ...p, userId: e.target.value }))}
              placeholder="User ID (UUID)"
            />
            <Select
              label="Action"
              value={draftFilters.action}
              onChange={(e) => setDraftFilters((p) => ({ ...p, action: e.target.value }))}
            >
              <option value="">Any action</option>
              {ACTIONS.map((a) => (
                <option key={a} value={a}>
                  {a}
                </option>
              ))}
            </Select>
            <Input
              label="Case"
              value={draftFilters.caseId}
              onChange={(e) => setDraftFilters((p) => ({ ...p, caseId: e.target.value }))}
              placeholder="Case ID (UUID)"
            />
            <div className="flex items-end">
              <Button variant="secondary" onClick={() => setFilters(draftFilters)} className="w-full">
                Apply filters
              </Button>
            </div>
          </div>
        </div>

        <div className="mt-6">
          {audit && audit.length === 0 ? (
            <EmptyState icon={Search} title="No audit entries" description="Actions will appear here as they occur." />
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-left border-collapse">
                <thead>
                  <tr className="border-b border-divider">
                    <th className="text-tag text-text-muted uppercase tracking-wider px-3 py-2">Time</th>
                    <th className="text-tag text-text-muted uppercase tracking-wider px-3 py-2">User</th>
                    <th className="text-tag text-text-muted uppercase tracking-wider px-3 py-2">Action</th>
                    <th className="text-tag text-text-muted uppercase tracking-wider px-3 py-2">Document</th>
                    <th className="text-tag text-text-muted uppercase tracking-wider px-3 py-2">Entry hash</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-divider">
                  {audit.map((entry) => (
                    <tr key={entry.id} className="hover:bg-surface-hover transition-colors">
                      <td className="px-3 py-3 text-body text-text-muted">
                        {formatDateTime(entry.occurredAt)}
                      </td>
                      <td className="px-3 py-3 text-body text-text">{entry.userEmail ?? entry.userId ?? '—'}</td>
                      <td className="px-3 py-3 text-body text-text-muted">{entry.action ?? '—'}</td>
                      <td className="px-3 py-3 text-body text-text-muted">{entry.documentTitle ?? '—'}</td>
                      <td className="px-3 py-3">
                        <HashText hash={entry.rowHash ?? ''} />
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>
      </div>
    </div>
  )
}
