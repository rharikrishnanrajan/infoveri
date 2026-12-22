import { useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { useForm, useWatch } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { ArrowLeft, CheckCircle2 } from 'lucide-react'
import { AuthLayout } from '../../app/layouts/AuthLayout.jsx'
import { Alert } from '../../components/Alert.jsx'
import { Button } from '../../components/Button.jsx'
import { Card } from '../../components/Card.jsx'
import { PasswordInput } from '../../components/PasswordInput.jsx'
import { PasswordStrength } from '../../components/PasswordStrength.jsx'
import { resetPassword } from '../../api/auth.js'
import { resetPasswordSchema } from '../../lib/validation.js'

export default function ResetPasswordPage() {
  const [searchParams] = useSearchParams()
  const token = (searchParams.get('token') ?? '').trim()
  const [done, setDone] = useState(false)
  const [formError, setFormError] = useState(null)

  const {
    register,
    handleSubmit,
    control,
    setError,
    formState: { errors, isSubmitting },
  } = useForm({
    resolver: zodResolver(resetPasswordSchema),
    defaultValues: { newPassword: '', confirmPassword: '' },
  })
  const newPassword = useWatch({ control, name: 'newPassword', defaultValue: '' })

  async function onSubmit(values) {
    setFormError(null)
    try {
      await resetPassword({ token, newPassword: values.newPassword })
      setDone(true)
    } catch (error) {
      const fieldErrors = Array.isArray(error?.fieldErrors) ? error.fieldErrors : []
      if (fieldErrors.length > 0) {
        for (const fe of fieldErrors) {
          if (fe.field === 'newPassword') {
            setError('newPassword', { message: fe.message })
          }
        }
        setFormError(fieldErrors.map((fe) => fe.message).join(' '))
      } else {
        setFormError(error?.message || 'Unable to set your password. Try again.')
      }
    }
  }

  if (!token) {
    return (
      <AuthLayout>
        <Card padded={false} className="p-6 sm:p-8">
          <h1 className="text-card-title font-semibold text-text">Set password</h1>
          <Alert tone="error" className="mt-4">
            This link is missing its token. Open the link from your email again or request a new one.
          </Alert>
          <div className="mt-5 flex flex-col gap-2">
            <Link to="/forgot-password" className="text-body font-semibold text-cyan hover:text-cyan-hover">
              Request a new link
            </Link>
            <Link
              to="/login"
              className="inline-flex min-h-11 items-center gap-2 text-body font-semibold text-cyan hover:text-cyan-hover"
            >
              <ArrowLeft className="size-4" aria-hidden="true" />
              Back to sign in
            </Link>
          </div>
        </Card>
      </AuthLayout>
    )
  }

  if (done) {
    return (
      <AuthLayout>
        <Card padded={false} className="p-6 sm:p-8">
          <CheckCircle2 className="size-8 text-cyan" aria-hidden="true" />
          <h1 className="mt-3 text-card-title font-semibold text-text">Password set</h1>
          <p className="mt-2 text-body text-text-muted">
            Your password has been updated. You can now sign in with your new password.
          </p>
          <Link
            to="/login"
            className="mt-5 inline-flex min-h-11 items-center gap-2 text-body font-semibold text-cyan hover:text-cyan-hover"
          >
            <ArrowLeft className="size-4" aria-hidden="true" />
            Back to sign in
          </Link>
        </Card>
      </AuthLayout>
    )
  }

  const tokenError =
    formError && /token|expired|invalid/i.test(formError)
      ? 'This link is invalid or has expired. Request a new link to continue.'
      : null

  return (
    <AuthLayout>
      <Card padded={false} className="p-6 sm:p-8">
        <h1 className="text-card-title font-semibold text-text">Set password</h1>
        <p className="mt-1 text-small text-text-muted">
          Choose a password for your account. This works for reset links and invitation links.
        </p>

        <form onSubmit={handleSubmit(onSubmit)} noValidate className="mt-5 flex flex-col gap-3">
          {tokenError ? (
            <Alert tone="error">
              {tokenError}{' '}
              <Link to="/forgot-password" className="font-semibold underline">
                Request a new link
              </Link>
            </Alert>
          ) : null}
          {formError && !tokenError ? <Alert tone="error">{formError}</Alert> : null}

          <PasswordInput
            label="New password"
            autoComplete="new-password"
            error={errors.newPassword?.message}
            {...register('newPassword')}
          />
          <PasswordStrength password={newPassword} />
          <PasswordInput
            label="Confirm password"
            autoComplete="new-password"
            error={errors.confirmPassword?.message}
            {...register('confirmPassword')}
          />
          <Button type="submit" loading={isSubmitting} className="mt-1 w-full">
            Set password
          </Button>
        </form>

        <Link
          to="/login"
          className="mt-4 inline-flex min-h-11 items-center gap-2 text-body font-semibold text-cyan hover:text-cyan-hover"
        >
          <ArrowLeft className="size-4" aria-hidden="true" />
          Back to sign in
        </Link>
      </Card>
    </AuthLayout>
  )
}
