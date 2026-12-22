import { useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { useQuery, useMutation } from '@tanstack/react-query'
import { useToast } from '../../hooks/useToast.js'
import { listCases } from '../../api/cases.js'
import { uploadDocument } from '../../api/documents.js'
import { DOCUMENT_TYPES } from '../../lib/constants.js'
import { PageHeader } from '../../components/PageHeader.jsx'
import { Card } from '../../components/Card.jsx'
import { Button } from '../../components/Button.jsx'
import { Input } from '../../components/Input.jsx'
import { Select } from '../../components/Select.jsx'
import { FileDropzone } from '../../components/FileDropzone.jsx'

export default function UploadDocumentPage() {
  const navigate = useNavigate()
  const [searchParams] = useSearchParams()
  const { toast } = useToast()
  const [selectedFile, setSelectedFile] = useState(null)
  const [uploading, setUploading] = useState(false)
  const [progress, setProgress] = useState(0)
  const [formData, setFormData] = useState({
    caseId: searchParams.get('caseId') ?? '',
    docType: '',
    title: '',
    classification: 'PUBLIC',
    tags: '',
    retentionPolicyId: '',
    signWithKey: false,
  })

  const { data: cases, isLoading: casesLoading } = useQuery({
    queryKey: ['cases'],
    queryFn: () => listCases({ size: 100 }).then((r) => r.content ?? []),
    enabled: true,
  })

  const uploadMutation = useMutation({
    mutationFn: async () => {
      if (!selectedFile) throw new Error('No file selected')
      setUploading(true)
      const progressPromise = new Promise((resolve) => {
        const interval = setInterval(() => {
          setProgress((p) => (p >= 95 ? p : p + Math.random() * 15))
        }, 200)
        resolve(() => clearInterval(interval))
      })
      try {
        await uploadDocument({
          caseId: formData.caseId,
          docType: formData.docType,
          title: formData.title,
          classification: formData.classification,
          tags: formData.tags.split(',').map((t) => t.trim()).filter(Boolean),
          retentionPolicyId: formData.retentionPolicyId || undefined,
          file: selectedFile,
        })
      } finally {
        setUploading(false)
        setProgress(100)
        await progressPromise
      }
    },
    onSuccess: () => {
      toast({ tone: 'success', title: 'Document uploaded', description: 'The file was encrypted and stored.' })
      navigate('/cases')
    },
    onError: (error) => {
      setUploading(false)
      toast({ tone: 'error', title: 'Upload failed', description: error.message || 'Unable to upload.' })
    },
  })

  if (casesLoading) {
    return (
      <div className="flex min-h-screen items-center justify-center">
        <div className="flex flex-col items-center gap-3">
          <div className="h-8 w-24 rounded-full bg-surface-hover animate-pulse" />
          <p className="text-small text-text-muted">Loading cases…</p>
        </div>
      </div>
    )
  }

  return (
    <div className="flex min-h-screen flex-col">
      <PageHeader
        title="Upload document"
        subtitle="Encrypt and store a new document version in a case."
        actions={
          <Button variant="secondary" onClick={() => navigate(-1)}>
            Cancel
          </Button>
        }
      />

      <div className="mx-auto w-full max-w-6xl px-4 py-6 md:px-10 md:py-8">
        <div className="grid gap-6 lg:grid-cols-2 lg:gap-10">
          <Card title="File and metadata" className="lg:col-span-1">
            <FileDropzone
              file={selectedFile}
              onFileChange={setSelectedFile}
              disabled={uploading}
            />
            {selectedFile && (
              <div className="mt-4 flex items-center gap-3 p-3 rounded-control border border-border-input bg-surface-nav">
                <span className="text-text-muted">{selectedFile.type}</span>
                <span className="ml-auto text-mono text-small text-text-muted">
                  {(selectedFile.size / 1024 / 1024).toFixed(2)} MB
                </span>
                <Button size="sm" variant="secondary" onClick={() => setSelectedFile(null)}>
                  Remove
                </Button>
              </div>
            )}
            <Input
              label="Title"
              value={formData.title}
              onChange={(e) => setFormData((prev) => ({ ...prev, title: e.target.value }))}
              placeholder="Document title"
              disabled={uploading}
            />
            <Select
              label="Document type"
              value={formData.docType}
              onChange={(e) => setFormData((prev) => ({ ...prev, docType: e.target.value }))}
              disabled={uploading}
            >
              <option value="">Select a type</option>
              {DOCUMENT_TYPES.map((type) => (
                <option key={type.value} value={type.value}>
                  {type.label}
                </option>
              ))}
            </Select>
            <Select
              label="Case"
              value={formData.caseId}
              onChange={(e) => setFormData((prev) => ({ ...prev, caseId: e.target.value }))}
              disabled={uploading || casesLoading}
            >
              <option value="">Select a case</option>
              {cases?.map((c) => (
                <option key={c.id} value={c.id}>
                  {c.caseNumber} — {c.title}
                </option>
              ))}
            </Select>
            <Select
              label="Classification"
              value={formData.classification}
              onChange={(e) => setFormData((prev) => ({ ...prev, classification: e.target.value }))}
              disabled={uploading}
            >
              <option value="PUBLIC">Public</option>
              <option value="CONFIDENTIAL">Confidential</option>
              <option value="SECRET">Secret</option>
            </Select>
            <Input
              label="Tags (comma separated)"
              value={formData.tags}
              onChange={(e) => setFormData((prev) => ({ ...prev, tags: e.target.value }))}
              placeholder="evidence, witness, exhibit"
              disabled={uploading}
            />
          </Card>

          <Card title="What happens on upload" className="lg:col-span-1">
            <ol className="list-decimal list-inside text-body text-text-muted space-y-3">
              <li>SHA-256 is calculated on the original file.</li>
              <li>The file is encrypted (AES-256-GCM) and stored in a private bucket.</li>
              <li>A document version is recorded in the database.</li>
              <li>An audit entry is written to the hash-chained log.</li>
            </ol>
            <div className="mt-6 p-4 rounded-control border border-border-input bg-surface-nav">
              <div className="flex items-start gap-3">
                <input
                  id="sign-with-key"
                  type="checkbox"
                  className="mt-1 shrink-0"
                  checked={formData.signWithKey}
                  onChange={(e) =>
                    setFormData((prev) => ({ ...prev, signWithKey: e.target.checked }))
                  }
                  disabled={uploading}
                />
                <label htmlFor="sign-with-key" className="text-body text-text cursor-pointer select-none">
                  Sign this document with my digital key
                </label>
                <p className="mt-2 text-small text-text-faint">
                  The private key is never uploaded or stored by the app.
                </p>
              </div>
            </div>
            <div className="mt-6 flex flex-col sm:flex-row gap-3">
              <Button
                onClick={uploadMutation.mutate}
                disabled={
                  uploading ||
                  !selectedFile ||
                  !formData.caseId ||
                  !formData.docType ||
                  !formData.title ||
                  uploadMutation.isPending
                }
                className="flex-1"
              >
                {uploading ? 'Uploading…' : 'Upload'}
              </Button>
              <Button variant="secondary" onClick={() => navigate(-1)} disabled={uploading}>
                Cancel
              </Button>
            </div>
            {uploading && (
              <div className="mt-4">
                <div className="flex items-center gap-2 mb-1">
                  <span className="text-small text-text-muted">Upload progress</span>
                  <span className="ml-auto text-mono text-small text-text-muted">{Math.round(progress)}%</span>
                </div>
                <div className="h-2 w-full rounded-full bg-surface-hover overflow-hidden">
                  <div
                    className="h-full bg-cyan text-bg"
                    style={{ width: `${progress}%` }}
                  />
                </div>
              </div>
            )}
          </Card>
        </div>
      </div>
    </div>
  )
}
