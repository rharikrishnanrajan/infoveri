import { z } from 'zod'

export const PASSWORD_MIN_LENGTH = 12
export const PASSWORD_MAX_LENGTH = 200

const requiredEmail = z
  .string()
  .trim()
  .min(1, 'Enter your email address')
  .pipe(z.email('Enter a valid email address'))

export const loginSchema = z.object({
  identifier: z.string().trim().min(1, 'Enter your email or badge ID'),
  password: z.string().min(1, 'Enter your password'),
})

export const forgotPasswordSchema = z.object({
  email: requiredEmail,
})

function newPasswordField(label = 'New password') {
  return z
    .string()
    .min(1, `${label} is required`)
    .min(PASSWORD_MIN_LENGTH, `Use at least ${PASSWORD_MIN_LENGTH} characters`)
    .max(PASSWORD_MAX_LENGTH, `Use at most ${PASSWORD_MAX_LENGTH} characters`)
}

export const resetPasswordSchema = z
  .object({
    newPassword: newPasswordField(),
    confirmPassword: z.string().min(1, 'Confirm your new password'),
  })
  .refine((values) => values.newPassword === values.confirmPassword, {
    message: 'Passwords do not match',
    path: ['confirmPassword'],
  })

export const changePasswordSchema = z
  .object({
    currentPassword: z.string().min(1, 'Enter your current password'),
    newPassword: newPasswordField(),
    confirmNewPassword: z.string().min(1, 'Confirm your new password'),
  })
  .refine((values) => values.newPassword === values.confirmNewPassword, {
    message: 'Passwords do not match',
    path: ['confirmNewPassword'],
  })

export const profileSchema = z.object({
  fullName: z
    .string()
    .trim()
    .min(1, 'Full name is required')
    .max(255, 'Full name must be at most 255 characters'),
})

export const PASSWORD_HINT = `At least ${PASSWORD_MIN_LENGTH} characters. Mix upper and lower case letters, a number and a symbol.`

export const createCaseSchema = z.object({
  caseNumber: z
    .string()
    .trim()
    .min(1, 'Enter a case number')
    .max(100, 'Case number must be at most 100 characters'),
  title: z
    .string()
    .trim()
    .min(1, 'Enter a case title')
    .max(500, 'Title must be at most 500 characters'),
  description: z
    .string()
    .trim()
    .max(10000, 'Description must be at most 10000 characters'),
  classification: z.enum(['PUBLIC', 'CONFIDENTIAL', 'SECRET'], {
    message: 'Select a classification',
  }),
  leadOfficerId: z.string().min(1, 'Select a lead officer'),
})
