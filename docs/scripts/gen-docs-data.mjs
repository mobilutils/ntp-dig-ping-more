#!/usr/bin/env node
// docs/scripts/gen-docs-data.mjs
//
// Generates data files derived from the docs tree.
//   node scripts/gen-docs-data.mjs           → write generated files (default, used by prebuild/predev)
//   node scripts/gen-docs-data.mjs --write   → same
//   node scripts/gen-docs-data.mjs --check   → write nothing; exit 1 if a generated file is stale
//                                              or any `_meta.js` key has no matching page/folder
//
// Generates:
//   docs/locales.ts  — existing routes per locale, used by LocaleSwitcher to disable the
//                      language button when the target page does not exist.
//   GENERATED blocks in pages/en/bulk-actions/sample-files-and-coverage.mdx
//                    — inventory, coverage and directory tree, computed from
//                      scripts/config-files_bulk-actions/*.json (corpus) plus
//                      docs/data/sample-files.json (hand-written scenario/outcome text).
//   GENERATED blocks in pages/{en,fr}/bulk-actions/pseudo-commands.mdx
//                    — canonical 12-keyword summary table from docs/data/pseudo-commands.json.
//   pages/en/bulk-actions/cheat-sheet.mdx
//                    — full print-friendly cheat sheet generated from docs/data/pseudo-commands.json.
// Note: MDX 2 rejects HTML comments (`<!-- ... -->`), so markers use JSX comments
// `{/* BEGIN GENERATED: name */}` / `{/* END GENERATED: name */}`.
import { existsSync, readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs'
import { dirname, join, relative, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const DOCS = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const PAGES = join(DOCS, 'pages')
const LOCALES = ['en', 'fr']
const PAGE_EXT = /\.(mdx|md|jsx|tsx)$/
const REPO = resolve(DOCS, '..')
const CORPUS = join(REPO, 'scripts', 'config-files_bulk-actions')
const GITHUB_BLOB = 'https://github.com/mobilutils/ntp-dig-ping-more/blob/main/scripts/config-files_bulk-actions/'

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

/** Replaces the content between `{/* BEGIN GENERATED: name * /}` and `{/* END GENERATED: name * /}`. */
function replaceBlock(text, name, body, file) {
  const re = new RegExp(`(\\{/\\* BEGIN GENERATED: ${name} \\*/\\})[\\s\\S]*?(\\{/\\* END GENERATED: ${name} \\*/\\})`)
  if (!re.test(text)) {
    errors.push(`${relative(DOCS, file)} has no "{/* BEGIN/END GENERATED: ${name} */}" markers`)
    return text
  }
  return text.replace(re, (_, begin, end) => `${begin}\n${body.trimEnd()}\n${end}`)
}

function emitBlocks(file, blocks) {
  if (!existsSync(file)) {
    errors.push(`${relative(DOCS, file)} is missing`)
    return
  }
  let text = readFileSync(file, 'utf8')
  for (const [name, body] of Object.entries(blocks)) text = replaceBlock(text, name, body, file)
  emit(file, text)
}

// ── 3. sample-file inventory / coverage / tree ────────────────────────────

const pseudoData = JSON.parse(readFileSync(join(DOCS, 'data', 'pseudo-commands.json'), 'utf8'))
const KEYWORDS = pseudoData.keywords.map((k) => k.keyword)

function loadSamples() {
  const meta = JSON.parse(readFileSync(join(DOCS, 'data', 'sample-files.json'), 'utf8'))
  const onDisk = readdirSync(CORPUS).filter((f) => f.endsWith('.json')).sort()
  const known = new Set(meta.files.map((f) => f.file))
  const cats = new Set(meta.categories.map((c) => c.id))
  for (const f of onDisk) if (!known.has(f)) errors.push(`sample file ${f} is not described in docs/data/sample-files.json`)
  for (const f of meta.files) {
    if (!onDisk.includes(f.file)) errors.push(`docs/data/sample-files.json lists ${f.file}, which is not in scripts/config-files_bulk-actions/`)
    if (!cats.has(f.category)) errors.push(`docs/data/sample-files.json: ${f.file} has unknown category "${f.category}"`)
  }
  // keywords used by each file (invalid/malformed files simply yield none)
  for (const f of meta.files) {
    f.keywords = new Set()
    try {
      const json = JSON.parse(readFileSync(join(CORPUS, f.file), 'utf8'))
      for (const v of Object.values(json.run ?? {})) {
        if (typeof v === 'string' && v.trim()) f.keywords.add(v.trim().split(/\s+/)[0].toLowerCase())
      }
    } catch { /* malformed on purpose */ }
  }
  return { cats: meta.categories, files: meta.files.filter((f) => onDisk.includes(f.file)) }
}

const esc = (s) => s.replace(/\|/g, '\\|')

function renderInventory({ cats, files }) {
  const out = []
  for (const c of cats) {
    const rows = files.filter((f) => f.category === c.id)
    if (!rows.length) continue
    out.push(`### ${c.title} (${rows.length} ${rows.length === 1 ? 'file' : 'files'})`, '')
    out.push('| File | Scenario | Expected outcome |', '|---|---|---|')
    for (const f of rows) {
      out.push(`| [\`${f.file}\`](${GITHUB_BLOB}${f.file}) | ${esc(f.scenario)} | ${esc(f.expected)} |`)
    }
    out.push('')
  }
  return out.join('\n')
}

function renderCoverage({ cats, files }) {
  const out = ['### By category', '', '| Category | Files | What it validates |', '|---|---|---|']
  for (const c of cats) {
    const n = files.filter((f) => f.category === c.id).length
    if (n) out.push(`| **${c.title}** | ${n} | ${esc(c.validates)} |`)
  }
  out.push(`| **Total** | **${files.length}** | |`, '')
  out.push('### By command keyword', '')
  out.push('Number of sample files that use each keyword at least once (malformed files count for nothing).', '')
  out.push('| Keyword | Files using it |', '|---|---|')
  const known = new Set(KEYWORDS)
  for (const k of KEYWORDS) {
    const n = files.filter((f) => f.keywords.has(k)).length
    out.push(`| \`${k}\` | ${n === 0 ? '0 (no sample yet)' : n} |`)
  }
  const other = files.filter((f) => [...f.keywords].some((k) => !known.has(k))).length
  out.push(`| other (rejected: \`UNKNOWN_COMMAND\`) | ${other} |`)
  return out.join('\n')
}

function renderTree({ files }) {
  const prefix = (f) => f.file.replace(/^blkacts_/, '').split('_')[0].replace(/\.json$/, '')
  const groups = new Map()
  for (const f of files) groups.set(prefix(f), (groups.get(prefix(f)) ?? 0) + 1)
  const entries = [...groups.entries()].sort((a, b) => a[0].localeCompare(b[0]))
  const lines = ['```text', 'scripts/config-files_bulk-actions/']
  entries.forEach(([p, n], i) => {
    const branch = i === entries.length - 1 ? '└──' : '├──'
    const name = n === 1 ? files.find((f) => prefix(f) === p).file : `blkacts_${p}_*.json`
    lines.push(`${branch} ${name.padEnd(40)} ← ${n} ${n === 1 ? 'file' : 'files'}`)
  })
  lines.push('```')
  return lines.join('\n')
}

function generateSampleDocs() {
  const samples = loadSamples()
  emitBlocks(join(PAGES, 'en', 'bulk-actions', 'sample-files-and-coverage.mdx'), {
    inventory: renderInventory(samples),
    coverage: renderCoverage(samples),
    tree: renderTree(samples),
  })
}

// ── 4. pseudo-commands keyword tables & cheat sheet ──────────────────────

function renderKeywordTable(locale) {
  const header = locale === 'fr' ? '| Mot-clé | Objectif |' : '| Keyword | Purpose |'
  const out = [header, '|---|---|']
  for (const entry of pseudoData.keywords) {
    const desc = locale === 'fr' ? entry.purpose_fr : entry.purpose
    out.push(`| \`${entry.keyword}\` | ${esc(desc)} |`)
  }
  return out.join('\n')
}

function renderCheatSheet() {
  const { minimalSkeleton, timeoutPrecedence, adbTrio, annotatedExample, keywords } = pseudoData
  const out = [
    '---',
    'title: Bulk Actions Cheat Sheet',
    'description: Compact reference for Bulk Actions JSON configs — minimal skeleton, all 12 pseudo-commands, timeout precedence, ADB workflow, and full example',
    '---',
    '',
    '{/* GENERATED FILE — do not edit; edit docs/data/pseudo-commands.json */}',
    '',
    '# Bulk Actions Cheat Sheet',
    '',
    'Dense, print-friendly summary generated from the canonical command set. For full rules and edge cases, follow the links at the bottom.',
    '',
    '---',
    '',
    '## Minimal JSON Skeleton & Header Fields',
    '',
    '```json',
    minimalSkeleton.json,
    '```',
    '',
  ]
  for (const h of minimalSkeleton.headerFields) {
    out.push(`- \`${h.field}\` — ${h.summary}`)
  }
  out.push(
    '',
    '---',
    '',
    `## All ${keywords.length} Pseudo-Commands`,
    '',
    '| Keyword | Syntax | Key flags | Example | IPv6 |',
    '|---|---|---|---|---|',
  )
  for (const k of keywords) {
    const flags = k.flags.length
      ? k.flags.map((f) => `\`${esc(f.flag)}\` ${esc(f.description)}`).join('; ')
      : esc(k.notes || '—')
    out.push(
      `| \`${k.keyword}\` | \`${esc(k.syntax)}\` | ${flags} | \`${esc(k.example)}\` | ${k.ipv6 ? 'Yes' : 'No'} |`,
    )
  }
  out.push(
    '',
    `**Timeout precedence:** ${timeoutPrecedence}`,
    '',
    '**Result statuses:** `SUCCESS`, `WARNING`, `ERROR`, `TIMEOUT`, `CLOSED`, `CANCELLED`, `COMMENT` — see the [Result Status Legend](/en/bulk-actions/pseudo-commands#result-status-legend) for icons and triggers.',
    '',
    '---',
    '',
    '## ADB Push / Run / Pull Trio',
    '',
    '```bash',
    '# 1. Push config to app private storage',
    adbTrio.push,
    '',
    '# 2. Launch with auto_run (boolean --ez, not --es; works cold or warm via onNewIntent)',
    adbTrio.run,
    '',
    '# 3. Pull generated report',
    adbTrio.pull,
    '```',
    '',
    '---',
    '',
    '## Full Annotated Example',
    '',
    '```json',
    annotatedExample,
    '```',
    '',
    '---',
    '',
    '## Canonical Details',
    '',
    '- [Pseudo-Commands Reference](/en/bulk-actions/pseudo-commands) — full flag semantics, `--ipv6` rules, safe allowlist (`UNKNOWN_COMMAND`), and status legend',
    '- [Bulk File Reference](/en/bulk-actions/bulk-file-reference) — complete JSON schema, `~/` path expansion, Proxy PAC rules, and validation errors',
    '- [Bulk Actions Quickstart](/en/bulk-actions/bulk-actions-create-use-jsonconfig) — UI walkthrough, manual ADB steps, and automation script',
    '- [Sample Files & Coverage](/en/bulk-actions/sample-files-and-coverage) — bundled sample configs and test coverage',
    '',
  )
  return out.join('\n')
}

function generatePseudoCommandDocs() {
  emitBlocks(join(PAGES, 'en', 'bulk-actions', 'pseudo-commands.mdx'), {
    keywords: renderKeywordTable('en'),
  })
  emitBlocks(join(PAGES, 'fr', 'bulk-actions', 'pseudo-commands.mdx'), {
    keywords: renderKeywordTable('fr'),
  })
  emit(join(PAGES, 'en', 'bulk-actions', 'cheat-sheet.mdx'), renderCheatSheet())
}

// ── run ───────────────────────────────────────────────────────────────────

generateSampleDocs()
generatePseudoCommandDocs()
checkMetaKeys()
emit(join(DOCS, 'locales.ts'), renderLocales())

if (errors.length) {
  // Write mode (prebuild/predev) only warns, so work-in-progress branches still build;
  // --check (CI) fails.
  for (const e of errors) console.error((checkMode ? '✗ ' : '⚠ ') + e)
  if (checkMode) process.exit(1)
}
console.log(checkMode ? '✓ docs data up to date' : '✓ docs data generated')
