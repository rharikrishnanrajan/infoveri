import { ShieldCheck } from 'lucide-react'
import { cn } from '../lib/cn.js'

// Drop the real asset at src/assets/logo.png; it is picked up automatically when present.
const logoModules = import.meta.glob('../assets/logo.png', { eager: true, query: '?url', import: 'default' })
const logoSrc = logoModules['../assets/logo.png']

const ICON_SIZES = {
  sm: 'size-8',
  md: 'size-10',
  lg: 'size-14',
  loading: 'size-[150px] md:size-[210px]',
}

const GLYPH_SIZES = {
  sm: 'size-5',
  md: 'size-6',
  lg: 'size-8',
  loading: 'size-[110px] md:size-[160px]',
}

const WORDMARK_SIZES = {
  sm: 'text-base',
  md: 'text-xl',
  lg: 'text-2xl',
  loading: 'text-wordmark-mobile md:text-wordmark',
}

export function Logo({ size = 'md', showWordmark = true, glow = false, className = '', wordmarkClassName = '' }) {
  return (
    <span className={cn('inline-flex items-center gap-3', className)}>
      {logoSrc ? (
        <img
          src={logoSrc}
          alt=""
          className={cn(
            'shrink-0 object-contain',
            size === 'loading' ? 'rounded-card' : 'rounded-nav',
            ICON_SIZES[size],
          )}
        />
      ) : (
        <span
          className={cn(
            'inline-flex shrink-0 items-center justify-center text-cyan',
            size === 'loading' ? 'rounded-card' : 'rounded-nav bg-gradient-to-br from-purple to-purple-bright',
            glow ? 'shadow-logo' : '',
            ICON_SIZES[size],
          )}
        >
          <ShieldCheck className={GLYPH_SIZES[size]} aria-hidden="true" />
        </span>
      )}
      {showWordmark ? (
        <span className={cn('font-bold tracking-tight text-text', WORDMARK_SIZES[size] ?? WORDMARK_SIZES.md, wordmarkClassName)}>
          Info<span className="text-cyan">veri</span>
        </span>
      ) : null}
    </span>
  )
}
