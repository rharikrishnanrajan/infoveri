import { useEffect, useState } from 'react'
import { Outlet } from 'react-router-dom'
import { AuthProvider } from '../features/auth/AuthProvider.jsx'
import { LoadingScreen } from './layouts/LoadingScreen.jsx'

const DEFAULT_SPLASH_DURATION_MS = import.meta.env.MODE === 'test' ? 0 : 1800

/**
 * Displays the splash LoadingScreen as the first screen on initial app launch
 * before revealing the active route (e.g., LoginScreen or authenticated app).
 */
export function SplashGate({ children, durationMs = DEFAULT_SPLASH_DURATION_MS }) {
  const [ready, setReady] = useState(() => durationMs <= 0)
  const [progress, setProgress] = useState(() => (durationMs <= 0 ? 100 : 12))

  useEffect(() => {
    if (durationMs <= 0) return undefined

    const start = performance.now()
    let frameId = 0

    function tick(now) {
      const elapsed = now - start
      const ratio = Math.min(1, elapsed / durationMs)
      // Ease-out curve so the bar fills briskly and settles smoothly at 100%.
      const eased = 1 - (1 - ratio) ** 2
      setProgress(Math.round(12 + eased * 88))

      if (ratio < 1) {
        frameId = requestAnimationFrame(tick)
      } else {
        setReady(true)
      }
    }

    frameId = requestAnimationFrame(tick)
    return () => cancelAnimationFrame(frameId)
  }, [durationMs])

  if (!ready) {
    return <LoadingScreen progress={progress} />
  }

  return children
}

export default function RootRoute() {
  return (
    <AuthProvider>
      <SplashGate>
        <Outlet />
      </SplashGate>
    </AuthProvider>
  )
}
