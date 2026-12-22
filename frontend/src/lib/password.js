const STRENGTH_LEVELS = ['Weak', 'Weak', 'Fair', 'Good', 'Strong']

export function evaluatePasswordStrength(password) {
  const value = typeof password === 'string' ? password : ''
  if (!value) {
    return { score: 0, label: 'Empty', percent: 0, checks: emptyChecks() }
  }

  const checks = {
    length: value.length >= 12,
    caseMix: /[a-z]/.test(value) && /[A-Z]/.test(value),
    number: /\d/.test(value),
    symbol: /[^A-Za-z0-9]/.test(value),
  }

  const passed = Object.values(checks).filter(Boolean).length
  const score = Math.min(passed, 4)
  const labels = ['Weak', 'Weak', 'Fair', 'Good', 'Strong']
  return {
    score,
    label: labels[score] ?? STRENGTH_LEVELS[0],
    percent: Math.round((score / 4) * 100),
    checks,
  }
}

function emptyChecks() {
  return { length: false, caseMix: false, number: false, symbol: false }
}
