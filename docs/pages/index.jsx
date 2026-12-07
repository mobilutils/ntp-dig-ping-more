import Head from 'next/head'
import { useRouter } from 'next/router'
import { useEffect } from 'react'

const BASE_PATH = process.env.BASE_PATH || ''

export default function Index() {
  const router = useRouter()

  useEffect(() => {
    const langs =
      typeof navigator !== 'undefined'
        ? navigator.languages?.length
          ? navigator.languages
          : [navigator.language || 'en']
        : ['en']
    const prefersFrench = langs.some((l) => l.toLowerCase().startsWith('fr'))
    router.replace(prefersFrench ? '/fr/' : '/en/')
  }, [router])

  return (
    <Head>
      <title>NTP DIG PING MORE — Documentation</title>
      <noscript>
        <meta httpEquiv="refresh" content={`0;url=${BASE_PATH}/en/`} />
      </noscript>
    </Head>
  )
}
