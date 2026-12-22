import { describe, expect, it } from 'vitest'
import { evaluatePasswordStrength } from './password.js'
import { loginSchema, resetPasswordSchema, PASSWORD_MIN_LENGTH } from './validation.js'

describe('password strength', () => {
  it('reports an empty password', () => {
    expect(evaluatePasswordStrength('')).toMatchObject({ score: 0, label: 'Empty', percent: 0 })
  })

  it('scores a short simple password as weak', () => {
    const result = evaluatePasswordStrength('abc')
    expect(result.score).toBe(0)
    expect(result.label).toBe('Weak')
    expect(result.checks.length).toBe(false)
  })

  it('increases with length, case mix, numbers and symbols', () => {
    expect(evaluatePasswordStrength('abcdefghijkl').label).toBe('Weak')
    expect(evaluatePasswordStrength('Abcdefghijkl').label).toBe('Fair')
    expect(evaluatePasswordStrength('Abcdefghijk1').label).toBe('Good')
    expect(evaluatePasswordStrength('Abcdefghij1!').label).toBe('Strong')
    expect(evaluatePasswordStrength('Abcdefghij1!').percent).toBe(100)
  })
})

describe('auth validation schemas', () => {
  it('requires an identifier and password on login', () => {
    const result = loginSchema.safeParse({ identifier: '  ', password: '' })
    expect(result.success).toBe(false)
    const errors = result.error.flatten().fieldErrors
    expect(errors.identifier[0]).toBe('Enter your email or badge ID')
    expect(errors.password[0]).toBe('Enter your password')
  })

  it('rejects matching passwords that are too short', () => {
    const result = resetPasswordSchema.safeParse({ newPassword: 'short', confirmPassword: 'short' })
    expect(result.success).toBe(false)
    expect(result.error.flatten().fieldErrors.newPassword[0]).toBe(
      `Use at least ${PASSWORD_MIN_LENGTH} characters`,
    )
  })

  it('requires matching new and confirm passwords', () => {
    const result = resetPasswordSchema.safeParse({
      newPassword: 'ValidPass1!',
      confirmPassword: 'Different1!',
    })
    expect(result.success).toBe(false)
    expect(result.error.flatten().fieldErrors.confirmPassword[0]).toBe('Passwords do not match')
  })

  it('accepts a valid reset form', () => {
    expect(
      resetPasswordSchema.safeParse({ newPassword: 'ValidPass123!', confirmPassword: 'ValidPass123!' })
        .success,
    ).toBe(true)
  })
})
