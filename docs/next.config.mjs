import nextra from 'nextra'

const withNextra = nextra({
    theme: 'nextra-theme-docs',
    themeConfig: './theme.config.jsx',
})

// basePath matches the GitHub repo name when served from GitHub Pages
// (https://mobilutils.github.io/ntp-dig-ping-more → '/ntp-dig-ping-more').
// Leave BASE_PATH unset for local dev or a custom domain.
const BASE_PATH = process.env.BASE_PATH || ''

export default withNextra({
    output: 'export',
    images: { unoptimized: true },
    basePath: BASE_PATH,
    // Expose BASE_PATH to client-side code (components/Img.tsx, LocaleSwitcher.tsx).
    // Without this block `process.env.BASE_PATH` is undefined in the browser bundle.
    env: { BASE_PATH },
})
