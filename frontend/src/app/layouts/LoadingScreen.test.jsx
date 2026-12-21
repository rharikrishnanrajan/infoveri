import { act, render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { LoadingScreen } from './LoadingScreen.jsx'
import { SplashGate } from '../RootRoute.jsx'

describe('LoadingScreen', () => {
  it('renders the Infoveri logo image, gradient progress bar, status, and security footer', () => {
    render(<LoadingScreen progress={45} />)

    const logo = screen.getByAltText('Infoveri — Secure Document Management')
    expect(logo).toBeInTheDocument()
    expect(logo).toHaveAttribute('src')

    const progressBar = screen.getByRole('progressbar', { name: 'Loading Infoveri' })
    expect(progressBar).toHaveAttribute('value', '45')
    expect(progressBar).toHaveAttribute('max', '100')
    expect(progressBar).toHaveClass('splash-progress')

    expect(screen.getByRole('status')).toHaveTextContent('Verifying secure connection…')
    expect(
      screen.getByText('Encrypted storage · SHA-256 verified · Every action audited'),
    ).toBeInTheDocument()
  })

  it('supports indeterminate progress when no value is supplied', () => {
    render(<LoadingScreen />)

    const progressBar = screen.getByRole('progressbar', { name: 'Loading Infoveri' })
    expect(progressBar).not.toHaveAttribute('value')
  })
})

describe('SplashGate', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('shows the loading screen first and reveals children after the splash duration', () => {
    render(
      <SplashGate durationMs={1000}>
        <div>Login screen</div>
      </SplashGate>,
    )

    expect(screen.getByAltText('Infoveri — Secure Document Management')).toBeInTheDocument()
    expect(screen.getByRole('progressbar', { name: 'Loading Infoveri' })).toBeInTheDocument()
    expect(screen.queryByText('Login screen')).not.toBeInTheDocument()

    act(() => {
      vi.advanceTimersByTime(1100)
    })

    expect(screen.getByText('Login screen')).toBeInTheDocument()
    expect(screen.queryByRole('progressbar', { name: 'Loading Infoveri' })).not.toBeInTheDocument()
  })
})
