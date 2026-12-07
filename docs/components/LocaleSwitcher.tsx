'use client'

import { useState, useEffect } from 'react'
import { useRouter } from 'next/router'
import { routes } from '../locales'

// docs/components/LocaleSwitcher.tsx
//
// Switches between /en and /fr while staying on the same page.
//  - hrefs always include the basePath (GitHub Pages serves under /ntp-dig-ping-more)
//  - if the page has no twin in the other locale (see locales.ts, generated), the
//    button is rendered disabled with a tooltip instead of linking to a 404.
const LOCALES = ['en', 'fr'] as const
type Locale = (typeof LOCALES)[number]

const UNAVAILABLE = 'Not available in this language'

function buttonStyle(active: boolean, disabled: boolean) {
  return {
    padding: '4px 12px',
    borderRadius: '4px',
    border: active ? '2px solid #3b82f6' : '1px solid #e5e7eb',
    background: active ? '#eff6ff' : 'transparent',
    textDecoration: 'none',
    color: 'inherit',
    cursor: disabled ? 'not-allowed' : 'pointer',
    opacity: disabled ? 0.4 : 1,
    fontSize: '14px',
    fontWeight: active ? '600' : '400',
  } as const
}

export default function LocaleSwitcher() {
  const [mounted, setMounted] = useState(false)
  const router = useRouter()

  useEffect(() => {
    setMounted(true)
  }, [])

  // Render nothing during SSR to avoid hydration mismatch
  if (!mounted) {
    return null
  }

  // router.asPath never contains the basePath; fall back to BASE_PATH env for safety.
  const base = router.basePath || process.env.BASE_PATH || ''
  const norm =
    router.asPath.split(/[?#]/)[0].replace(/\.html$/, '').replace(/\/$/, '') || '/'
  const current: Locale = norm === '/fr' || norm.startsWith('/fr/') ? 'fr' : 'en'
  const page = norm.replace(/^\/(en|fr)(?=\/|$)/, '') || '/'

  const href = (l: Locale) => `${base}/${l}${page === '/' ? '' : page}`
  const exists = (l: Locale) => l === current || routes[l].includes(page)

  return (
    <div style={{ display: 'flex', gap: '12px', alignItems: 'center', justifyContent: 'center', marginTop: '24px' }}>
      {LOCALES.map((l) =>
        exists(l) ? (
          <a
            key={l}
            href={href(l)}
            hrefLang={l}
            aria-current={l === current ? 'true' : undefined}
            style={buttonStyle(l === current, false)}
          >
            {l.toUpperCase()}
          </a>
        ) : (
          <span
            key={l}
            role="link"
            aria-disabled="true"
            title={UNAVAILABLE}
            style={buttonStyle(false, true)}
          >
            {l.toUpperCase()}
          </span>
        ),
      )}
    </div>
  )
}
