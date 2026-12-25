import { useQuery } from '@tanstack/react-query'
import { getSharedWithMe } from '../../api/shares.js'
import { Share2 } from 'lucide-react'
import { PageHeader } from '../../components/PageHeader.jsx'
import { StatusPill } from '../../components/StatusPill.jsx'
import { EmptyState } from '../../components/EmptyState.jsx'

export default function SharedWithMePage() {
  const { data: shares, isLoading } = useQuery({
    queryKey: ['shares-with-me'],
    queryFn: () => getSharedWithMe().then((r) => r.content ?? []),
  })

  if (isLoading) {
    return (
      <div className="flex min-h-screen items-center justify-center">
        <div className="flex flex-col items-center gap-3">
          <div className="h-8 w-24 rounded-full bg-surface-hover animate-pulse" />
          <p className="text-small text-text-muted">Loading shares…</p>
        </div>
      </div>
    )
  }

  return (
    <div className="flex min-h-screen flex-col">
      <PageHeader title="Shared with me" subtitle="Documents shared with you, with access level and expiry." />

      <div className="mx-auto w-full max-w-6xl px-4 py-6 md:px-10 md:py-8">
        {shares && shares.length === 0 ? (
          <EmptyState
            icon={Share2}
            title="No documents shared with you"
            description="When someone shares a document, it will appear here."
          />
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="border-b border-divider">
                  <th className="text-tag text-text-muted uppercase tracking-wider px-3 py-2">Document</th>
                  <th className="text-tag text-text-muted uppercase tracking-wider px-3 py-2">Shared by</th>
                  <th className="text-tag text-text-muted uppercase tracking-wider px-3 py-2">Access</th>
                  <th className="text-tag text-text-muted uppercase tracking-wider px-3 py-2">Expires</th>
                  <th className="text-tag text-text-muted uppercase tracking-wider px-3 py-2">Status</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-divider">
                {shares.map((s) => (
                  <tr key={s.shareId ?? s.id} className="hover:bg-surface-hover transition-colors">
                    <td className="px-3 py-3">
                      <p className="text-body text-text font-medium">{s.documentTitle}</p>
                      <p className="text-small text-text-muted">{s.docType}</p>
                    </td>
                    <td className="px-3 py-3 text-body text-text-muted">{s.sharedBy?.fullName ?? '—'}</td>
                    <td className="px-3 py-3 text-body text-text">{s.access}</td>
                    <td className="px-3 py-3 text-body text-text-muted">
                      {s.expiresAt ? new Date(s.expiresAt).toLocaleDateString() : '—'}
                    </td>
                    <td className="px-3 py-3">
                      <StatusPill status="ACTIVE" />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </div>
  )
}
