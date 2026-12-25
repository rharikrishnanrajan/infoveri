import axios from 'axios'

const DEFAULT_MESSAGES = {
  400: 'The request could not be completed.',
  401: 'Your session has expired. Sign in again.',
  403: 'You do not have permission to do that.',
  404: 'The requested item could not be found.',
  409: 'That conflicts with existing data.',
  413: 'The file is too large.',
}

export class ApiError extends Error {
  constructor(message, options = {}) {
    super(message)
    this.name = 'ApiError'
    this.status = options.status ?? 0
    this.code = options.code ?? null
    this.requestId = options.requestId ?? null
    this.fieldErrors = options.fieldErrors ?? []
    this.path = options.path ?? null
    this.network = options.network ?? false
    this.canceled = options.canceled ?? false
  }
}

export function toApiError(error) {
  if (error instanceof ApiError) return error

  if (axios.isCancel(error) || error?.code === 'ERR_CANCELED') {
    return new ApiError('Request was canceled.', { canceled: true })
  }

  const response = error?.response
  if (!response) {
    const timedOut = error?.code === 'ECONNABORTED'
    return new ApiError(
      timedOut
        ? 'The server took too long to respond. Try again.'
        : 'Unable to reach the server. Check your connection and try again.',
      { network: true },
    )
  }

  const data = response.data && typeof response.data === 'object' ? response.data : {}
  const message =
    typeof data.message === 'string' && data.message.trim()
      ? data.message
      : (DEFAULT_MESSAGES[response.status] ?? 'Something went wrong. Try again.')

  return new ApiError(message, {
    status: response.status,
    code: typeof data.code === 'string' ? data.code : null,
    requestId: typeof data.requestId === 'string' && data.requestId.trim() ? data.requestId.trim() : null,
    fieldErrors: Array.isArray(data.fieldErrors) ? data.fieldErrors : [],
    path: typeof data.path === 'string' ? data.path : null,
  })
}

export function fieldErrorFor(apiError, field) {
  return apiError?.fieldErrors?.find((item) => item.field === field)?.message ?? null
}
