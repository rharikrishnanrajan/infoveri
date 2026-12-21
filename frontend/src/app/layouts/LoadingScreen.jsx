import splashLogo from '../../assets/splash-logo.png'

/**
 * Full-screen mobile-app-style splash/loading screen shown before authentication.
 * Renders determinate progress when `progress` (0–100) is provided, or an indeterminate
 * gradient bar otherwise.
 */
export function LoadingScreen({ progress } = {}) {
  const isDeterminate = typeof progress === 'number' && Number.isFinite(progress)
  const clampedProgress = isDeterminate ? Math.min(100, Math.max(0, progress)) : undefined

  return (
    <main className="loading-backdrop flex min-h-dvh w-full flex-col items-center justify-between px-6 py-8">
      <div aria-hidden="true" className="h-4" />

      <div className="flex w-full max-w-xs flex-col items-center justify-center text-center">
        <div className="loading-logo relative flex items-center justify-center">
          <img
            src={splashLogo}
            alt="Infoveri — Secure Document Management"
            className="size-[180px] rounded-[28px] border border-white/15 object-cover shadow-logo sm:size-[210px]"
          />
        </div>

        <progress
          aria-label="Loading Infoveri"
          max={isDeterminate ? 100 : undefined}
          value={clampedProgress}
          className="splash-progress mt-8 h-1.5 w-60 max-w-full sm:w-72"
        />

        <p role="status" aria-live="polite" className="mt-4 text-body text-text-muted">
          Verifying secure connection…
        </p>
      </div>

      <footer className="pb-1 text-center text-small text-text-faint">
        Encrypted storage · SHA-256 verified · Every action audited
      </footer>
    </main>
  )
}
