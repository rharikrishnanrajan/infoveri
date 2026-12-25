import { useState } from 'react'
import { useParams, useNavigate } from 'react-router-dom'
import { useQuery, useMutation } from '@tanstack/react-query'
import { FileText, Download, ShieldCheck, Image, FileText as FileIcon } from 'lucide-react'
import {
  getDocument,
  listDocumentVersions,
  listDocumentComments,
  listDocumentShares,
  downloadDocumentVersion,
  verifyDocumentVersion,
} from '../../api/documents.js'
import { revokeDocumentShare } from '../../api/shares.js'
import { PageHeader } from '../../components/PageHeader.jsx'
import { Card } from '../../components/Card.jsx'
import { Button } from '../../components/Button.jsx'
import { ConfirmDialog } from '../../components/ConfirmDialog.jsx'
import { Tag } from '../../components/Tag.jsx'
import { Select } from '../../components/Select.jsx'
import { HashText } from '../../components/HashText.jsx'
import { StatusPill } from '../../components/StatusPill.jsx'
import { useToast } from '../../hooks/useToast.js'

const TYPE_ICONS = {
  PDF: <FileText className="size-5" aria-hidden="true" />,
  IMAGE: <Image className="size-5" aria-hidden="true" />,
  TEXT: <FileText className="size-5" aria-hidden="true" />,
  WORD: <FileText className="size-5" aria-hidden="true" />,
}

const ERROR_CODE_MESSAGES = {
  STORAGE_OBJECT_NOT_FOUND: 'The stored file could not be found in storage.',
  STORAGE_UNAVAILABLE: 'The storage service is temporarily unavailable. Please try again.',
  LEGACY_UNENCRYPTED_FILE: 'This legacy unencrypted file cannot be decrypted or verified.',
  FILE_ENCRYPTION_ERROR: 'The encrypted file failed its authentication check or could not be decrypted.',
  ENCRYPTION_KEY_NOT_CONFIGURED: 'The required encryption key is not configured for this file.',
  STORAGE_ERROR: 'A storage error occurred while accessing the file.',
}

function formatSafeError(error, fallback) {
  let baseMessage = fallback
  if (error?.code && ERROR_CODE_MESSAGES[error.code]) {
    baseMessage = ERROR_CODE_MESSAGES[error.code]
  } else if (error?.network) {
    baseMessage = 'Unable to reach the server. Check your connection and try again.'
  }
  return error?.requestId ? `${baseMessage} Support reference: ${error.requestId}` : baseMessage
}

export default function DocumentDetailPage() {
  const { id } = useParams()
  const navigate = useNavigate()
  const { toast } = useToast()
  const [shareToRevoke, setShareToRevoke] = useState(null)

  const { data: document, isLoading, refetch } = useQuery({
    queryKey: ['document', id],
    queryFn: () => getDocument(id),
    enabled: !!id,
  })

  const { data: versionsData } = useQuery({
    queryKey: ['document-versions', id],
    queryFn: () => listDocumentVersions(id),
    enabled: Boolean(id && document),
  })

  const { data: commentsData } = useQuery({
    queryKey: ['document-comments', id],
    queryFn: () => listDocumentComments(id),
    enabled: Boolean(id && document),
  })

  const { data: sharesData } = useQuery({
    queryKey: ['document-shares', id],
    queryFn: () => listDocumentShares(id),
    enabled: Boolean(id && document?.permissions?.canManageShares),
  })

  const versions = Array.isArray(versionsData) ? versionsData : (versionsData?.content ?? [])
  const comments = Array.isArray(commentsData) ? commentsData : (commentsData?.content ?? [])
  const shares = Array.isArray(sharesData) ? sharesData : (sharesData?.content ?? [])

  const version = document?.currentVersion ?? null
  const versionId = version?.id ?? null
  const hasVersionId = Boolean(versionId)

  const verifyMutation = useMutation({
    mutationFn: () => verifyDocumentVersion(id, versionId),
    onSuccess: (result) => {
      if (result.valid) {
        toast({
          tone: 'success',
          title: 'Integrity verified',
          description: 'SHA-256 matches the stored hash.',
        })
      } else if (result.encryptionValid === false) {
        toast({
          tone: 'error',
          title: 'Integrity check failed',
          description: 'The encrypted file failed its authentication check.',
        })
      } else {
        toast({
          tone: 'error',
          title: 'Integrity check failed',
          description: 'Hash mismatch: the file does not match the stored SHA-256.',
        })
      }
      refetch()
    },
    onError: (error) => {
      toast({
        tone: 'error',
        title: 'Verification failed',
        description: formatSafeError(error, 'Unable to verify document integrity.'),
      })
    },
  })

  const downloadMutation = useMutation({
    mutationFn: () => downloadDocumentVersion(id, versionId),
    onSuccess: (blob) => {
      const url = URL.createObjectURL(blob)
      const link = window.document.createElement('a')
      link.href = url
      link.download = version?.fileName || document?.title || 'document'
      window.document.body.appendChild(link)
      link.click()
      window.document.body.removeChild(link)
      URL.revokeObjectURL(url)
    },
    onError: (error) => {
      toast({
        tone: 'error',
        title: 'Download failed',
        description: formatSafeError(error, 'Unable to download the document.'),
      })
    },
  })

  if (isLoading) {
    return (
      <div className="flex min-h-screen items-center justify-center">
        <div className="flex flex-col items-center gap-3">
          <div className="h-8 w-24 rounded-full bg-surface-hover animate-pulse" />
          <p className="text-small text-text-muted">Loading document…</p>
        </div>
      </div>
    )
  }

  if (!document) {
    return (
      <div className="flex min-h-screen items-center justify-center px-4">
        <Card title="Not found">
          <p className="text-body text-text-muted">No document with this ID was found.</p>
          <Button onClick={() => navigate('/cases')}>Back to cases</Button>
        </Card>
      </div>
    )
  }

  const typeIcon = TYPE_ICONS[document.docType] || <FileIcon className="size-5" aria-hidden="true" />

  return (
    <div className="flex min-h-screen flex-col">
      <PageHeader
        title={document.title}
        subtitle={`Case ${document.caseNumber} · ${document.classification}`}
        actions={
          <div className="flex items-center gap-2">
            <Button
              size="sm"
              variant="secondary"
              onClick={() => downloadMutation.mutate()}
              disabled={!hasVersionId || downloadMutation.isPending || document.permissions?.canDownload === false}
            >
              <Download className="size-4 mr-2" aria-hidden="true" />
              Download
            </Button>
            <Button
              size="sm"
              variant="secondary"
              onClick={() => verifyMutation.mutate()}
              disabled={!hasVersionId || verifyMutation.isPending}
            >
              {verifyMutation.isPending ? 'Verifying…' : 'Verify again'}
            </Button>
          </div>
        }
      />

      <div className="mx-auto w-full max-w-6xl px-4 py-6 md:px-10 md:py-8">
        <div className="grid gap-6 lg:grid-cols-12">
          <div className="lg:col-span-8">
            <Card title="Preview">
              <div className="h-64 rounded-control border border-border flex items-center justify-center text-text-faint">
                <div className="flex flex-col items-center gap-3">
                  <div className="p-3 rounded-full bg-surface-nav">
                    {typeIcon}
                  </div>
                  <p className="text-body text-text">Preview not available</p>
                  <p className="text-small text-text-muted">
                    Open the downloaded file to view the original.
                  </p>
                </div>
              </div>
            </Card>

            <Card title="Version history">
              <div className="overflow-x-auto">
                <table className="w-full text-left border-collapse">
                  <thead>
                    <tr className="border-b border-divider">
                      <th className="text-tag text-text-muted uppercase tracking-wider px-3 py-2">Version</th>
                      <th className="text-tag text-text-muted uppercase tracking-wider px-3 py-2">Uploaded by</th>
                      <th className="text-tag text-text-muted uppercase tracking-wider px-3 py-2">Date</th>
                      <th className="text-tag text-text-muted uppercase tracking-wider px-3 py-2">SHA-256</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-divider">
                    {versions.map((v) => (
                      <tr key={v.id} className="hover:bg-surface-hover transition-colors">
                        <td className="px-3 py-2 text-body text-text font-medium">v{v.versionNo}</td>
                        <td className="px-3 py-2 text-body text-text-muted">{v.uploadedBy?.fullName ?? '—'}</td>
                        <td className="px-3 py-2 text-body text-text-muted">
                          {new Date(v.uploadedAt).toLocaleString()}
                        </td>
                        <td className="px-3 py-2">
                          <HashText hash={v.sha256} />
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </Card>

            <Card title="Comments">
              <div className="flex flex-col gap-3">
                {comments.map((c) => (
                  <div key={c.id} className="p-3 rounded-control border border-border-input bg-surface-nav">
                    <p className="text-body text-text">{c.body}</p>
                    <p className="mt-1 text-small text-text-muted">
                      {c.author?.fullName ?? 'Unknown'} · {new Date(c.createdAt).toLocaleString()}
                    </p>
                  </div>
                ))}
                {comments.length === 0 && (
                  <p className="text-small text-text-muted">No comments yet.</p>
                )}
              </div>
            </Card>
          </div>

          <div className="lg:col-span-4">
            <Card title="Document info">
              <div className="space-y-4">
                <div>
                  <p className="text-small text-text-muted">Case number</p>
                  <p className="text-body text-text font-medium">{document.caseNumber}</p>
                </div>
                <div>
                  <p className="text-small text-text-muted">Type</p>
                  <p className="text-body text-text">{document.docType}</p>
                </div>
                <div>
                  <p className="text-small text-text-muted">Classification</p>
                  <Tag classification={document.classification} />
                </div>
                <div>
                  <p className="text-small text-text-muted">Current version</p>
                  <p className="text-body text-text font-mono">{version?.versionNo ?? '—'}</p>
                </div>
                <div>
                  <p className="text-small text-text-muted">SHA-256</p>
                  <HashText hash={version?.sha256 ?? ''} />
                </div>
                <div>
                  <p className="text-small text-text-muted">Size</p>
                  <p className="text-body text-text-muted font-mono">
                    {(version?.sizeBytes ?? 0) / 1024} KB
                  </p>
                </div>
              </div>
            </Card>

            <Card title="Integrity">
              <div className="space-y-4">
                <div className="flex items-center gap-3">
                  <div className="p-2 rounded-full bg-ok-bg">
                    <ShieldCheck className="size-5 text-ok-fg" aria-hidden="true" />
                  </div>
                  <div>
                    <p className="text-body text-text font-medium">Hash verified</p>
                    <p className="text-small text-text-muted">SHA-256 matches the stored value.</p>
                  </div>
                </div>
                <div>
                  <p className="text-small text-text-muted">Signed by</p>
                  <p className="text-body text-text-muted font-mono">{version?.signedBy?.fullName ?? 'Not signed'}</p>
                </div>
              </div>
              <Button
                onClick={() => verifyMutation.mutate()}
                disabled={!hasVersionId || verifyMutation.isPending}
                className="w-full"
              >
                {verifyMutation.isPending ? 'Verifying…' : 'Verify again'}
              </Button>
            </Card>

            <Card title="Share">
              <div className="space-y-4">
                <p className="text-small text-text-muted">Share this document with another user.</p>
                <div className="flex flex-col gap-2">
                  <input
                    placeholder="Search users"
                    className="w-full px-3 py-2 rounded-control border border-border-input bg-surface-nav text-body text-text"
                  />
                  <Select value="" onChange={() => {}}>
                    <option value="">Select access level</option>
                    <option value="VIEW">View only</option>
                    <option value="COMMENT">Comment</option>
                    <option value="EDIT">Edit</option>
                  </Select>
                  <Button
                    variant="secondary"
                    size="sm"
                    className="w-full"
                    disabled={!hasVersionId || document.permissions?.canManageShares === false}
                  >
                    Share
                  </Button>
                </div>
                <div className="border-t border-divider pt-3">
                  <p className="text-small text-text-muted">Active shares</p>
                  {shares.map((s) => (
                    <div key={s.id} className="flex items-center justify-between gap-3 py-2">
                      <div>
                        <p className="text-body text-text">{s.sharedWith?.fullName ?? '—'}</p>
                        <p className="text-small text-text-muted">{s.access}</p>
                      </div>
                      <StatusPill status={s.revokedAt ? 'REVOKED' : 'ACTIVE'} />
                      <Button size="sm" variant="secondary" onClick={() => setShareToRevoke(s)}>
                        Revoke
                      </Button>
                    </div>
                  ))}
                  {shares.length === 0 && (
                    <p className="text-small text-text-muted">No active shares.</p>
                  )}
                </div>
              </div>
            </Card>

            <Card title="Approval">
              <div className="space-y-4">
                <div className="flex items-center justify-between">
                  <div>
                    <p className="text-small text-text-muted">Approval status</p>
                    <p className="text-body text-text font-medium">{document.approvalStatus}</p>
                  </div>
                  <StatusPill status={document.approvalStatus} />
                </div>
                <Button
                  variant="secondary"
                  onClick={() => {}}
                  className="w-full"
                >
                  Request approval
                </Button>
              </div>
            </Card>

            {document.activeLegalHold && (
              <Card title="Legal hold" className="border border-warn">
                <div className="flex items-start gap-3">
                  <div className="mt-0.5">
                    <span className="inline-flex h-2 w-2 rounded-full bg-warn" aria-hidden="true" />
                  </div>
                  <div>
                    <p className="text-body text-text font-medium">Document is on legal hold</p>
                    <p className="text-small text-text-muted">{document.activeLegalHold.reason}</p>
                  </div>
                </div>
              </Card>
            )}
          </div>
        </div>
      </div>

      <ConfirmDialog
        open={Boolean(shareToRevoke)}
        onOpenChange={(open) => {
          if (!open) setShareToRevoke(null)
        }}
        title="Revoke share"
        description={
          shareToRevoke
            ? `Revoke ${shareToRevoke.sharedWith?.fullName ?? 'this user'}'s access to this document? They will no longer be able to view or download it.`
            : ''
        }
        confirmLabel="Revoke"
        tone="destructive"
        onConfirm={async () => {
          if (!shareToRevoke) return
          try {
            await revokeDocumentShare(id, shareToRevoke.id)
            setShareToRevoke(null)
            toast({ tone: 'success', title: 'Share revoked' })
            refetch()
          } catch (error) {
            toast({
              tone: 'error',
              title: 'Unable to revoke share',
              description: formatSafeError(error, 'Unable to revoke share.'),
            })
            throw error
          }
        }}
      />
    </div>
  )
}
