const DISALLOWED_PREFIXES = ['/login', '/accept-terms', '/forgot-password', '/reset-password', '/403']

export function resolveReturnPath(from, fallback = '/') {
  if (typeof from !== 'string' || !from.startsWith('/') || from.startsWith('//') || from.startsWith('/\\')) {
    return fallback
  }
  if (/[\r\n]/.test(from)) return fallback
  if (DISALLOWED_PREFIXES.some((prefix) => from === prefix || from.startsWith(`${prefix}/`) || from.startsWith(`${prefix}?`))) {
    return fallback
  }
  return from
}

export function currentPath(location) {
  return `${location.pathname}${location.search}${location.hash}`
}
