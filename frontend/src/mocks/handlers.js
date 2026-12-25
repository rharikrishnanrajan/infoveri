import { http, HttpResponse } from 'msw/http'
import { createInitialState } from './data.js'

const API = '*/api'

const CASE_SORT_FIELDS = new Set([
  'caseNumber',
  'title',
  'classification',
  'status',
  'createdAt',
  'updatedAt',
  'closedAt',
])
const DOCUMENT_SORT_FIELDS = new Set([
  'title',
  'docType',
  'classification',
  'approvalStatus',
  'createdAt',
  'updatedAt',
])
const VALID_ACCESS_LEVELS = ['VIEW', 'COMMENT', 'UPLOAD', 'EDIT']
const VALID_CLASSIFICATIONS = ['PUBLIC', 'CONFIDENTIAL', 'SECRET']
const APPROVER_ROLES = ['ADMIN', 'PROSECUTOR', 'COURT_CLERK']

let store = createInitialState()

export function resetMockState() {
  store = createInitialState()
}

function toUserDto(user) {
  return {
    id: user.id,
    fullName: user.fullName,
    email: user.email,
    role: user.role,
    department: user.department,
    status: user.status,
    twoFactorEnabled: user.twoFactorEnabled,
    keyFingerprint: user.keyFingerprint,
  }
}

function toUserRef(user) {
  return user ? { id: user.id, fullName: user.fullName } : null
}

function errorBody(status, error, message, code, path, fieldErrors) {
  return {
    timestamp: new Date().toISOString(),
    status,
    error,
    message,
    path,
    code,
    fieldErrors,
  }
}

function errorResponse(request, status, error, message, { code = null, fieldErrors } = {}) {
  return HttpResponse.json(
    errorBody(status, error, message, code, new URL(request.url).pathname, fieldErrors),
    { status },
  )
}

function unauthenticated(request) {
  return errorResponse(request, 401, 'Unauthorized', 'Not authenticated')
}

function forbidden(request, message = 'Access denied') {
  return errorResponse(request, 403, 'Forbidden', message)
}

function notFound(request, message) {
  return errorResponse(request, 404, 'Not Found', message)
}

function validationFailed(request, fieldErrors) {
  return errorResponse(request, 400, 'Bad Request', 'Validation failed', { fieldErrors })
}

function authUser(request) {
  const header = request.headers.get('Authorization') ?? ''
  const match = header.match(/^Bearer mock-token-(.+)$/)
  if (!match) return null
  return store.users.find((user) => user.id === match[1]) ?? null
}

async function sha256Hex(text) {
  if (globalThis.crypto?.subtle) {
    const digest = await globalThis.crypto.subtle.digest('SHA-256', new TextEncoder().encode(text))
    return Array.from(new Uint8Array(digest))
      .map((byte) => byte.toString(16).padStart(2, '0'))
      .join('')
  }
  let hash = 5381
  let output = ''
  for (let index = 0; index < 64; index += 1) {
    hash = ((hash << 5) + hash + text.charCodeAt(index % Math.max(text.length, 1))) >>> 0
    output += (hash & 0xff).toString(16).padStart(2, '0')
  }
  return output
}

function findUser(userId) {
  return store.users.find((user) => user.id === userId) ?? null
}

function findCase(caseId) {
  return store.cases.find((item) => item.id === caseId) ?? null
}

function findMember(caseId, userId) {
  return (
    store.caseMembers.find((member) => member.caseId === caseId && member.userId === userId) ?? null
  )
}

function caseAccessLevel(user, caseItem) {
  if (!user || !caseItem) return null
  if (user.role === 'ADMIN') return 'EDIT'
  if (user.role === 'AUDITOR') return 'VIEW'
  if (caseItem.leadOfficerId === user.id) return 'EDIT'
  return findMember(caseItem.id, user.id)?.access ?? null
}

function canAccessCase(user, caseItem) {
  return Boolean(caseAccessLevel(user, caseItem))
}

function canAccessSecretDocuments(user, caseItem) {
  if (!canAccessCase(user, caseItem)) return false
  if (user.role === 'ADMIN' || user.role === 'AUDITOR') return true
  if (caseItem.leadOfficerId === user.id) return true
  return findMember(caseItem.id, user.id)?.access === 'EDIT'
}

function canAccessDocument(user, document) {
  if (!user || !document) return false
  const caseItem = findCase(document.caseId)
  if (!canAccessCase(user, caseItem)) return false
  return document.classification !== 'SECRET' || canAccessSecretDocuments(user, caseItem)
}

function toCaseSummary(caseItem, user) {
  return {
    id: caseItem.id,
    caseNumber: caseItem.caseNumber,
    title: caseItem.title,
    description: caseItem.description,
    classification: caseItem.classification,
    status: caseItem.status,
    leadOfficer: toUserRef(findUser(caseItem.leadOfficerId)),
    accessLevel: caseAccessLevel(user, caseItem),
    createdAt: caseItem.createdAt,
    updatedAt: caseItem.updatedAt,
    closedAt: caseItem.closedAt ?? null,
  }
}

function toCaseDetail(caseItem, user) {
  return {
    ...toCaseSummary(caseItem, user),
    createdBy: toUserRef(findUser(caseItem.createdById)),
    memberCount: store.caseMembers.filter((member) => member.caseId === caseItem.id).length,
    documentCount: store.documents.filter((document) => document.caseId === caseItem.id).length,
  }
}

function toDocumentVersion(document, uploadedById) {
  if (!document.currentVersionId) return null
  return {
    id: document.currentVersionId,
    versionNo: document.currentVersionNo ?? 1,
    fileName: `${document.title.toLowerCase().replace(/[^a-z0-9]+/g, '-')}.pdf`,
    mimeType: 'application/pdf',
    sizeBytes: 24576,
    sha256: document.sha256 ?? null,
    signed: false,
    signature: null,
    signedBy: null,
    signedAt: null,
    uploadedBy: toUserRef(findUser(uploadedById) ?? store.users[0]),
    uploadedAt: document.updatedAt ?? document.createdAt,
  }
}

function toDocumentDetail(document) {
  const caseItem = findCase(document.caseId)
  const ownerId = caseItem?.createdById ?? store.users[0]?.id
  return {
    id: document.id,
    caseId: document.caseId,
    caseNumber: caseItem?.caseNumber ?? null,
    docType: document.docType,
    title: document.title,
    classification: document.classification,
    tags: [...(document.tags ?? [])],
    approvalStatus: document.approvalStatus,
    currentVersion: toDocumentVersion(document, ownerId),
    retentionPolicy: null,
    activeLegalHold: null,
    createdBy: toUserRef(findUser(ownerId) ?? store.users[0]),
    createdAt: document.createdAt,
    updatedAt: document.updatedAt,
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
  }
}

function toDocumentSummary(document) {
  return {
    id: document.id,
    docType: document.docType,
    title: document.title,
    classification: document.classification,
    tags: [...(document.tags ?? [])],
    approvalStatus: document.approvalStatus,
    currentVersionId: document.currentVersionId ?? null,
    currentVersionNo: document.currentVersionNo ?? null,
    sha256: document.sha256 ?? null,
    createdAt: document.createdAt,
    updatedAt: document.updatedAt,
  }
}

function toMemberDto(member) {
  const user = findUser(member.userId)
  return {
    userId: member.userId,
    fullName: user?.fullName ?? null,
    email: user?.email ?? null,
    role: user?.role ?? null,
    access: member.access,
    addedBy: toUserRef(findUser(member.addedById)),
    addedAt: member.addedAt,
  }
}

function toActivityDto(activity) {
  const user = findUser(activity.userId)
  return {
    id: activity.id,
    occurredAt: activity.occurredAt,
    userId: activity.userId,
    userEmail: user?.email ?? null,
    userFullName: user?.fullName ?? null,
    action: activity.action,
    entityType: activity.entityType ?? null,
    entityId: activity.entityId ?? null,
    caseId: activity.caseId ?? null,
    documentId: activity.documentId ?? null,
    documentTitle: activity.documentTitle ?? null,
    details: activity.details ?? {},
  }
}

function addActivity(entry) {
  const nextId = store.activities.reduce((max, item) => Math.max(max, item.id ?? 0), 0) + 1
  store.activities.unshift({
    id: nextId,
    occurredAt: new Date().toISOString(),
    entityType: null,
    entityId: null,
    documentId: null,
    documentTitle: null,
    details: {},
    ...entry,
  })
}

function parseSort(url, allowedFields, fallback) {
  const raw = url.searchParams.get('sort')
  if (!raw) return fallback
  const [field, rawDirection] = raw.split(',')
  if (!field || !allowedFields.has(field)) return fallback
  return { field, direction: rawDirection === 'asc' ? 'asc' : 'desc' }
}

function compareValues(a, b) {
  if (a === b) return 0
  if (a === null || a === undefined) return 1
  if (b === null || b === undefined) return -1
  if (typeof a === 'string' && typeof b === 'string') return a.localeCompare(b)
  return a < b ? -1 : 1
}

function sortItems(items, { field, direction }, extractValue) {
  return [...items].sort((a, b) => {
    const result = compareValues(extractValue(a, field), extractValue(b, field))
    return direction === 'asc' ? result : -result
  })
}

function paginate(items, url) {
  const rawPage = Number.parseInt(url.searchParams.get('page') ?? '0', 10)
  const rawSize = Number.parseInt(url.searchParams.get('size') ?? '20', 10)
  const page = Number.isFinite(rawPage) && rawPage > 0 ? rawPage : 0
  const size = Number.isFinite(rawSize) && rawSize > 0 ? Math.min(rawSize, 100) : 20
  const totalElements = items.length
  const totalPages = Math.ceil(totalElements / size)
  const content = items.slice(page * size, page * size + size)
  return { content, page, size, totalElements, totalPages }
}

export const handlers = [
  http.post(`${API}/auth/login`, async ({ request }) => {
    const body = await request.json().catch(() => ({}))
    const identifier = String(body.identifier ?? '').trim().toLowerCase()
    const password = String(body.password ?? '')

    if (identifier === 'locked@infoveri.test') {
      return errorResponse(
        request,
        403,
        'Forbidden',
        'Account locked due to 5 failed login attempts. Try again in 15 minutes.',
        { code: 'ACCOUNT_LOCKED' },
      )
    }

    const user = store.users.find(
      (item) => item.email.toLowerCase() === identifier || item.badgeId.toLowerCase() === identifier,
    )
    if (!user || user.password !== password) {
      return errorResponse(request, 401, 'Unauthorized', 'Invalid credentials')
    }
    if (user.status === 'DISABLED') {
      return errorResponse(request, 403, 'Forbidden', 'Account is disabled', { code: 'ACCOUNT_DISABLED' })
    }
    if (user.status === 'INVITED') {
      return errorResponse(request, 403, 'Forbidden', 'Account is not activated', { code: 'ACCOUNT_INVITED' })
    }

    return HttpResponse.json({
      token: `mock-token-${user.id}`,
      expiresAt: new Date(Date.now() + 8 * 60 * 60 * 1000).toISOString(),
      user: toUserDto(user),
      legalAccepted: user.legalAccepted,
    })
  }),

  http.get(`${API}/auth/me`, ({ request }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    return HttpResponse.json(toUserDto(user))
  }),

  http.post(`${API}/auth/forgot-password`, async () => {
    return new HttpResponse(null, { status: 204 })
  }),

  http.post(`${API}/auth/reset-password`, async ({ request }) => {
    const body = await request.json().catch(() => ({}))
    const token = String(body.token ?? '')
    if (!token || token === 'invalid' || token === 'expired') {
      return errorResponse(request, 400, 'Bad Request', 'Invalid or expired reset token')
    }
    return new HttpResponse(null, { status: 204 })
  }),

  http.get(`${API}/legal/status`, ({ request }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    return HttpResponse.json({
      termsVersion: '1.0',
      privacyVersion: '1.0',
      accepted: user.legalAccepted,
      acceptedAt: user.acceptedAt,
    })
  }),

  http.post(`${API}/legal/accept`, async ({ request }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const body = await request.json().catch(() => ({}))
    if (!body.termsVersion || !body.privacyVersion) {
      return validationFailed(request, [
        { field: 'termsVersion', message: 'Terms version is required' },
      ])
    }
    user.legalAccepted = true
    user.acceptedAt = new Date().toISOString()
    return new HttpResponse(null, { status: 204 })
  }),

  http.put(`${API}/users/me`, async ({ request }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const body = await request.json().catch(() => ({}))
    const fullName = String(body.fullName ?? '').trim()
    if (!fullName) {
      return validationFailed(request, [{ field: 'fullName', message: 'Full name is required' }])
    }
    user.fullName = fullName
    return HttpResponse.json(toUserDto(user))
  }),

  http.put(`${API}/users/me/password`, async ({ request }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const body = await request.json().catch(() => ({}))
    if (String(body.currentPassword ?? '') !== user.password) {
      return errorResponse(request, 400, 'Bad Request', 'Current password is incorrect')
    }
    if (!String(body.newPassword ?? '').trim()) {
      return errorResponse(request, 400, 'Bad Request', 'New password must not be blank')
    }
    user.password = String(body.newPassword)
    return new HttpResponse(null, { status: 204 })
  }),

  http.put(`${API}/users/me/signing-key`, async ({ request }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const body = await request.json().catch(() => ({}))
    const pem = String(body.publicKeyPem ?? '').trim()
    if (!pem) {
      return errorResponse(request, 400, 'Bad Request', 'Public key PEM must not be blank')
    }
    user.keyFingerprint = await sha256Hex(pem)
    return HttpResponse.json(toUserDto(user))
  }),

  http.get(`${API}/users/lookup`, ({ request }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const url = new URL(request.url)
    const q = (url.searchParams.get('q') ?? '').trim().toLowerCase()
    const role = url.searchParams.get('role')

    let results = store.users.filter((item) => item.status === 'ACTIVE')
    if (role) results = results.filter((item) => item.role === role)
    if (q) {
      results = results.filter((item) =>
        [item.fullName, item.email, item.badgeId].some((value) =>
          String(value ?? '').toLowerCase().includes(q),
        ),
      )
    }
    return HttpResponse.json(
      [...results]
        .sort((a, b) => a.fullName.localeCompare(b.fullName))
        .map((item) => ({ id: item.id, fullName: item.fullName, role: item.role })),
    )
  }),

  http.get(`${API}/dashboard`, ({ request }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)

    const accessibleCases = store.cases.filter((item) => canAccessCase(user, item))
    const accessibleCaseIds = new Set(accessibleCases.map((item) => item.id))
    const accessibleDocuments = store.documents.filter(
      (document) => accessibleCaseIds.has(document.caseId) && canAccessDocument(user, document),
    )

    const activeCases = accessibleCases.filter((item) => item.status !== 'CLOSED').length
    const documents = accessibleDocuments.length
    const pendingApprovals = APPROVER_ROLES.includes(user.role)
      ? accessibleDocuments.filter((document) => document.approvalStatus === 'PENDING').length
      : 0
    const integrityStatus =
      documents === 0
        ? 'UNVERIFIED'
        : accessibleDocuments.every((document) => Boolean(document.sha256))
          ? 'VERIFIED'
          : 'PARTIAL'
    const recentDocuments = sortItems(
      accessibleDocuments,
      { field: 'updatedAt', direction: 'desc' },
      (document, field) => document[field],
    )
      .slice(0, 5)
      .map(toDocumentSummary)
    const recentActivity = sortItems(
      store.activities.filter((activity) => !activity.caseId || accessibleCaseIds.has(activity.caseId)),
      { field: 'occurredAt', direction: 'desc' },
      (activity, field) => activity[field],
    )
      .slice(0, 10)
      .map(toActivityDto)

    return HttpResponse.json({
      activeCases,
      documents,
      pendingApprovals,
      integrityStatus,
      recentDocuments,
      recentActivity,
    })
  }),

  http.get(`${API}/cases`, ({ request }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const url = new URL(request.url)

    let cases = store.cases.filter((item) => canAccessCase(user, item))
    const q = (url.searchParams.get('q') ?? '').trim().toLowerCase()
    if (q) {
      cases = cases.filter((item) =>
        [item.caseNumber, item.title, item.description ?? ''].some((value) =>
          String(value).toLowerCase().includes(q),
        ),
      )
    }
    const status = url.searchParams.get('status')
    if (status) cases = cases.filter((item) => item.status === status)

    const sort = parseSort(url, CASE_SORT_FIELDS, { field: 'updatedAt', direction: 'desc' })
    const sorted = sortItems(cases, sort, (item, field) => item[field])
    const paged = paginate(sorted, url)
    return HttpResponse.json({
      ...paged,
      content: paged.content.map((item) => toCaseSummary(item, user)),
    })
  }),

  http.post(`${API}/cases`, async ({ request }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    if (user.role === 'AUDITOR') return forbidden(request)

    const body = await request.json().catch(() => ({}))
    const errors = []
    const caseNumber = typeof body.caseNumber === 'string' ? body.caseNumber.trim() : ''
    const title = typeof body.title === 'string' ? body.title.trim() : ''
    const description = typeof body.description === 'string' ? body.description : ''

    if (!caseNumber) errors.push({ field: 'caseNumber', message: 'Case number is required' })
    else if (caseNumber.length > 100) {
      errors.push({ field: 'caseNumber', message: 'Case number must be at most 100 characters' })
    }
    if (!title) errors.push({ field: 'title', message: 'Title is required' })
    else if (title.length > 500) {
      errors.push({ field: 'title', message: 'Title must be at most 500 characters' })
    }
    if (description.length > 10000) {
      errors.push({ field: 'description', message: 'Description must be at most 10000 characters' })
    }
    if (!VALID_CLASSIFICATIONS.includes(body.classification)) {
      errors.push({ field: 'classification', message: 'Classification is required' })
    }
    let leadOfficer = null
    if (!body.leadOfficerId) {
      errors.push({ field: 'leadOfficerId', message: 'Lead officer is required' })
    } else {
      leadOfficer = findUser(body.leadOfficerId)
      if (!leadOfficer) {
        errors.push({ field: 'leadOfficerId', message: 'Lead officer not found' })
      }
    }
    if (errors.length > 0) return validationFailed(request, errors)

    if (store.cases.some((item) => item.caseNumber === caseNumber)) {
      return errorResponse(request, 409, 'Conflict', 'Case number already exists')
    }

    const now = new Date().toISOString()
    const created = {
      id: globalThis.crypto?.randomUUID?.() ?? `${Date.now()}-${Math.random().toString(16).slice(2)}`,
      caseNumber,
      title,
      description,
      classification: body.classification,
      status: 'UNDER_INVESTIGATION',
      leadOfficerId: leadOfficer.id,
      createdById: user.id,
      createdAt: now,
      updatedAt: now,
      closedAt: null,
    }
    store.cases.push(created)
    addActivity({
      userId: user.id,
      action: 'CASE_CREATED',
      entityType: 'CASE',
      entityId: created.id,
      caseId: created.id,
      details: { caseNumber, classification: created.classification },
    })
    return HttpResponse.json(toCaseDetail(created, user), { status: 201 })
  }),

  http.get(`${API}/cases/:id`, ({ request, params }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const caseItem = findCase(params.id)
    if (!caseItem) return notFound(request, 'Case not found')
    if (!canAccessCase(user, caseItem)) return forbidden(request)
    return HttpResponse.json(toCaseDetail(caseItem, user))
  }),

  http.get(`${API}/cases/:id/members`, ({ request, params }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const caseItem = findCase(params.id)
    if (!caseItem) return notFound(request, 'Case not found')
    if (!canAccessCase(user, caseItem)) return forbidden(request)
    const members = store.caseMembers
      .filter((member) => member.caseId === caseItem.id)
      .sort((a, b) => compareValues(a.addedAt, b.addedAt))
      .map(toMemberDto)
    return HttpResponse.json(members)
  }),

  http.put(`${API}/cases/:id/members/:userId`, async ({ request, params }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const caseItem = findCase(params.id)
    if (!caseItem) return notFound(request, 'Case not found')
    if (!canAccessCase(user, caseItem) || caseAccessLevel(user, caseItem) !== 'EDIT') {
      return forbidden(request)
    }

    const body = await request.json().catch(() => ({}))
    if (!VALID_ACCESS_LEVELS.includes(body.access)) {
      return validationFailed(request, [{ field: 'access', message: 'Access level is required' }])
    }
    const target = findUser(params.userId)
    if (!target) return notFound(request, 'User not found')
    if (target.status === 'DISABLED') {
      return errorResponse(request, 400, 'Bad Request', 'Cannot add a disabled user to a case')
    }
    if (caseItem.leadOfficerId === target.id) {
      return errorResponse(request, 400, 'Bad Request', 'Lead officer access cannot be changed here')
    }

    let member = findMember(caseItem.id, target.id)
    if (member) {
      if (member.access !== body.access) {
        member.access = body.access
        addActivity({
          userId: user.id,
          action: 'CASE_MEMBER_UPDATED',
          entityType: 'CASE',
          entityId: caseItem.id,
          caseId: caseItem.id,
          details: { userId: target.id, access: body.access },
        })
      }
    } else {
      member = {
        caseId: caseItem.id,
        userId: target.id,
        access: body.access,
        addedById: user.id,
        addedAt: new Date().toISOString(),
      }
      store.caseMembers.push(member)
      addActivity({
        userId: user.id,
        action: 'CASE_MEMBER_ADDED',
        entityType: 'CASE',
        entityId: caseItem.id,
        caseId: caseItem.id,
        details: { userId: target.id, access: body.access },
      })
    }
    return HttpResponse.json(toMemberDto(member))
  }),

  http.delete(`${API}/cases/:id/members/:userId`, ({ request, params }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const caseItem = findCase(params.id)
    if (!caseItem) return notFound(request, 'Case not found')
    if (!canAccessCase(user, caseItem) || caseAccessLevel(user, caseItem) !== 'EDIT') {
      return forbidden(request)
    }
    const target = findUser(params.userId)
    if (!target) return notFound(request, 'User not found')
    if (caseItem.leadOfficerId === target.id) {
      return errorResponse(
        request,
        400,
        'Bad Request',
        'Lead officer cannot be removed; change the lead officer instead',
      )
    }
    const member = findMember(caseItem.id, target.id)
    if (!member) return notFound(request, 'Case member not found')
    store.caseMembers = store.caseMembers.filter(
      (item) => !(item.caseId === caseItem.id && item.userId === target.id),
    )
    addActivity({
      userId: user.id,
      action: 'CASE_MEMBER_REMOVED',
      entityType: 'CASE',
      entityId: caseItem.id,
      caseId: caseItem.id,
      details: { userId: target.id },
    })
    return new HttpResponse(null, { status: 204 })
  }),

  http.get(`${API}/cases/:id/documents`, ({ request, params }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const caseItem = findCase(params.id)
    if (!caseItem) return notFound(request, 'Case not found')
    if (!canAccessCase(user, caseItem)) return forbidden(request)
    const url = new URL(request.url)

    let documents = store.documents.filter((document) => document.caseId === caseItem.id)
    if (!canAccessSecretDocuments(user, caseItem)) {
      documents = documents.filter((document) => document.classification !== 'SECRET')
    }
    const sort = parseSort(url, DOCUMENT_SORT_FIELDS, { field: 'createdAt', direction: 'desc' })
    const sorted = sortItems(documents, sort, (document, field) => document[field])
    const paged = paginate(sorted, url)
    return HttpResponse.json({
      ...paged,
      content: paged.content.map(toDocumentSummary),
    })
  }),

  http.get(`${API}/documents/:id`, ({ request, params }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const document = store.documents.find((item) => item.id === params.id)
    if (!document || !canAccessDocument(user, document)) {
      return notFound(request, 'Document not found')
    }
    return HttpResponse.json(toDocumentDetail(document))
  }),

  http.get(`${API}/documents/:id/versions`, ({ request, params }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const document = store.documents.find((item) => item.id === params.id)
    if (!document || !canAccessDocument(user, document)) {
      return notFound(request, 'Document not found')
    }
    const version = toDocumentVersion(document)
    return HttpResponse.json(version ? [version] : [])
  }),

  http.get(`${API}/documents/:id/comments`, ({ request, params }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const document = store.documents.find((item) => item.id === params.id)
    if (!document || !canAccessDocument(user, document)) {
      return notFound(request, 'Document not found')
    }
    return HttpResponse.json({
      content: [],
      page: 0,
      size: 20,
      totalElements: 0,
      totalPages: 0,
    })
  }),

  http.get(`${API}/documents/:id/shares`, ({ request, params }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const document = store.documents.find((item) => item.id === params.id)
    if (!document || !canAccessDocument(user, document)) {
      return notFound(request, 'Document not found')
    }
    return HttpResponse.json([])
  }),

  http.post(`${API}/documents/:id/versions/:versionId/verify`, ({ request, params }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const document = store.documents.find((item) => item.id === params.id)
    if (!document || !canAccessDocument(user, document)) {
      return notFound(request, 'Document not found')
    }
    if (document.currentVersionId !== params.versionId) {
      return notFound(request, 'Version not found')
    }
    return HttpResponse.json({
      valid: true,
      encryptionValid: true,
      expectedSha256: document.sha256,
      actualSha256: document.sha256,
      checkedAt: new Date().toISOString(),
    })
  }),

  http.get(`${API}/documents/:id/versions/:versionId/download`, ({ request, params }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const document = store.documents.find((item) => item.id === params.id)
    if (!document || !canAccessDocument(user, document)) {
      return notFound(request, 'Document not found')
    }
    if (document.currentVersionId !== params.versionId) {
      return notFound(request, 'Version not found')
    }
    return new HttpResponse('mock-pdf-content', {
      status: 200,
      headers: {
        'Content-Type': 'application/pdf',
        'Content-Disposition': `attachment; filename="${document.title}.pdf"`,
      },
    })
  }),

  http.get(`${API}/documents/:id/chain-of-custody`, async ({ request, params }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const document = store.documents.find((item) => item.id === params.id)
    if (!document || !canAccessDocument(user, document)) {
      return notFound(request, 'Document not found')
    }

    const caseItem = findCase(document.caseId)
    const recorded = store.activities
      .filter((activity) => activity.documentId === document.id)
      .sort((a, b) => compareValues(a.occurredAt, b.occurredAt))

    const events =
      recorded.length > 0
        ? recorded
        : [
            {
              id: 9000 + parseInt(document.id.slice(-4), 16),
              occurredAt: document.createdAt,
              userId: caseItem?.createdById ?? user.id,
              action: 'DOCUMENT_CREATED',
              documentId: document.id,
              documentTitle: document.title,
              details: { versionNo: 1 },
            },
          ]

    const timeline = []
    let prevHash = '0'.repeat(64)
    for (const event of events) {
      const actor = findUser(event.userId)
      const rowHash = await sha256Hex(`${event.id}:${event.action}:${event.occurredAt}`)
      timeline.push({
        id: event.id,
        occurredAt: event.occurredAt,
        userId: event.userId,
        userEmail: actor?.email ?? null,
        action: event.action,
        entityType: 'DOCUMENT',
        entityId: document.id,
        caseId: document.caseId,
        details: event.details ?? {},
        prevHash,
        rowHash,
      })
      prevHash = rowHash
    }
    return HttpResponse.json(timeline)
  }),

  http.get(`${API}/notifications`, ({ request }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const url = new URL(request.url)
    const unread = url.searchParams.get('unread')
    let items = store.notifications.filter((item) => item.userId === user.id)
    if (unread === 'true') items = items.filter((item) => !item.read)
    items = items.sort((a, b) => new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime())
    return HttpResponse.json(items)
  }),

  http.post(`${API}/notifications/:id/read`, async ({ request, params }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    const notification = store.notifications.find((item) => item.id === params.id && item.userId === user.id)
    if (!notification) return notFound(request, 'Notification not found')
    notification.read = true
    return new HttpResponse(null, { status: 204 })
  }),

  http.post(`${API}/notifications/read-all`, async ({ request }) => {
    const user = authUser(request)
    if (!user) return unauthenticated(request)
    for (const notification of store.notifications) {
      if (notification.userId === user.id) notification.read = true
    }
    return new HttpResponse(null, { status: 204 })
  }),
]
