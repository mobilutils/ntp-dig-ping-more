#!/usr/bin/env node
// docs/scripts/gen-docs-data.mjs
//
// Generates data files derived from the docs tree.
//   node scripts/gen-docs-data.mjs           → write generated files (default, used by prebuild/predev)
//   node scripts/gen-docs-data.mjs --write   → same
//   node scripts/gen-docs-data.mjs --check   → write nothing; exit 1 if a generated file is stale
//                                              or any `_meta.js` key has no matching page/folder
//
// Currently generates:
//   docs/locales.ts  — existing routes per locale, used by LocaleSwitcher to disable the
//                      language button when the target page does not exist.
import { existsSync, readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs'
import { dirname, join, relative, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const DOCS = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const PAGES = join(DOCS, 'pages')
const LOCALES = ['en', 'fr']
const PAGE_EXT = /\.(mdx|md|jsx|tsx)$/

const checkMode = process.argv.includes('--check')
const errors = []

// ── helpers ──────────────────────────────────────────────────────────────

function walk(dir) {
  const out = []
  for (const name of readdirSync(dir).sort()) {
    const full = join(dir, name)
    if (statSync(full).isDirectory()) out.push(...walk(full))
    else out.push(full)
  }
  return out
}

/** Route of a page file relative to its locale root, e.g. `/developers/ntp-client`. */
function routeOf(file, localeDir) {
  let rel = relative(localeDir, file).split('\\').join('/').replace(PAGE_EXT, '')
  if (rel === 'index') return '/'
  if (rel.endsWith('/index')) rel = rel.slice(0, -'/index'.length)
  return '/' + rel
}

function loadMeta(file) {
  const src = readFileSync(file, 'utf8')
  const mod = { exports: {} }
  // eslint-disable-next-line no-new-func
  new Function('module', src.replace(/export\s+default/, 'module.exports ='))(mod)
  return mod.exports
}

// ── 1. dead `_meta.js` keys ───────────────────────────────────────────────

function checkMetaKeys() {
  for (const file of walk(PAGES).filter((f) => f.endsWith('/_meta.js'))) {
    const dir = dirname(file)
    const meta = loadMeta(file)
    for (const [key, value] of Object.entries(meta)) {
      if (key === '*') continue
      if (value && typeof value === 'object' && (value.type === 'separator' || value.href)) continue
      const hasPage = ['.mdx', '.md', '.jsx', '.tsx'].some((ext) => existsSync(join(dir, key + ext)))
      const hasFolder = existsSync(join(dir, key)) && statSync(join(dir, key)).isDirectory()
      if (!hasPage && !hasFolder) {
        errors.push(`dead _meta key "${key}" in ${relative(DOCS, file)} (no matching page or folder)`)
      }
    }
  }
}

// ── 2. docs/locales.ts ────────────────────────────────────────────────────

function renderLocales() {
  const lines = [
    '// GENERATED FILE — do not edit. Run `npm run gen` (or any build) to regenerate.',
    '// Source: scripts/gen-docs-data.mjs — lists the routes that exist in each locale.',
    '',
    "export const locales = ['en', 'fr'] as const",
    "export type Locale = (typeof locales)[number]",
    '',
    '/** Routes relative to the locale root ("/" = locale home). */',
    'export const routes: Record<Locale, string[]> = {',
  ]
  for (const locale of LOCALES) {
    const dir = join(PAGES, locale)
    const routes = [
      ...new Set(
        walk(dir)
          .filter((f) => PAGE_EXT.test(f) && !f.endsWith('_meta.js'))
          .map((f) => routeOf(f, dir)),
      ),
    ].sort()
    lines.push(`  ${locale}: [`)
    for (const r of routes) lines.push(`    '${r}',`)
    lines.push('  ],')
  }
  lines.push('}', '')
  return lines.join('\n')
}

function emit(path, content) {
  const current = existsSync(path) ? readFileSync(path, 'utf8') : null
  if (current === content) return
  if (checkMode) errors.push(`${relative(DOCS, path)} is stale — run "npm run gen" and commit the result`)
  else writeFileSync(path, content)
}

// ── run ───────────────────────────────────────────────────────────────────

checkMetaKeys()
emit(join(DOCS, 'locales.ts'), renderLocales())

if (errors.length) {
  // Write mode (prebuild/predev) only warns, so work-in-progress branches still build;
  // --check (CI) fails.
  for (const e of errors) console.error((checkMode ? '✗ ' : '⚠ ') + e)
  if (checkMode) process.exit(1)
}
console.log(checkMode ? '✓ docs data up to date' : '✓ docs data generated')
