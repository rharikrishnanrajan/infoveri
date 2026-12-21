import { describe, expect, it } from 'vitest'
import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import ReactMarkdown from 'react-markdown'
import rehypeSanitize from 'rehype-sanitize'
import { resolveReturnPath } from '../features/auth/returnPath.js'

describe('Frontend security controls', () => {
  it('blocks open redirects in resolveReturnPath', () => {
    expect(resolveReturnPath('https://evil.example')).toBe('/')
    expect(resolveReturnPath('//evil.example')).toBe('/')
    expect(resolveReturnPath('/\\evil.example')).toBe('/')
    expect(resolveReturnPath('javascript:alert(1)')).toBe('/')
    expect(resolveReturnPath('/cases\r\nSet-Cookie: a=b')).toBe('/')
    expect(resolveReturnPath('/login')).toBe('/')
    expect(resolveReturnPath('/cases/123?tab=docs')).toBe('/cases/123?tab=docs')
  })

  it('sanitizes XSS payloads in Markdown legal pages', () => {
    const payload = 'Hello <img src=x onerror=alert(1)> [click](javascript:alert(1))'
    const { container } = render(
      <MemoryRouter>
        <ReactMarkdown rehypePlugins={[rehypeSanitize]}>{payload}</ReactMarkdown>
      </MemoryRouter>,
    )
    expect(container.querySelector('img')).toBeNull()
    const link = screen.getByText('click').closest('a')
    expect(link?.getAttribute('href')).toBeNull()
  })
})
