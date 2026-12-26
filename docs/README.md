# Documentation Contributor Guide (`docs/`)

This site is built with **Nextra 2** / **Next.js 14** (`output: 'export'`) and deployed to GitHub Pages under `basePath: /ntp-dig-ping-more` whenever a `ghpages/*` or `docs/*` branch changes `docs/**`, `scripts/config-files_bulk-actions/**`, or `.github/workflows/deploy-docs-to-github-pages.yml`.

## Structure & Naming Rules

- **One screen = one page** under `pages/<locale>/available-features/` (14 screen pages + `index.mdx`).
- **Kebab-case slugs only** — lowercase letters, digits, and hyphens. **Never** use parentheses `(...)` or spaces in file or folder names (they break Markdown links).
- **No numeric prefixes on headings** (`## Create a JSON Config`, not `## 1. Create a JSON Config`) so URL anchors stay stable when sections are added or reordered.
- **Every `_meta.js` key must resolve** to an `.mdx`/`.md`/`.jsx`/`.tsx` page or subfolder (other than `type: 'separator'` or external `href` items).
- **Frontmatter required** on every `.mdx`/`.md` page: `title` and `description` (in French for `pages/fr/`).
- **Markdown links only** — avoid raw `<a>` tags in prose; use Nextra's `<Img src="/images/..." alt="..." />` component (`components/Img.tsx`) for images so `BASE_PATH` is handled properly.
- **No Kotlin symbols outside `developers/`** — class names, method names, and call diagrams belong exclusively under `pages/en/developers/`.

## EN / FR Parity Policy

- **User-facing pages** (`getting-started`, `available-features/*`, `bulk-actions/*`) share identical slugs in `pages/en/` and `pages/fr/`.
- **Translated vs. stubbed reference pages:**
  - Full FR pages: home, getting-started, all 14 `available-features/*` pages, `bulk-actions/index`, `bulk-actions/bulk-actions-create-use-jsonconfig`, `bulk-actions/pseudo-commands`, and `privacy-policy`.
  - Translation stubs (for heavy reference/generated pages): frontmatter, a warning `Callout` (`"Cette page n'est pas encore traduite — consultez la version anglaise."`), a link to the EN page, and an `(EN)` suffix in `pages/fr/**/_meta.js`.
- **`developers/` is EN-only by design.** `LocaleSwitcher.tsx` reads the generated route manifest (`docs/locales.ts`) and renders the `FR` button disabled with a tooltip when no FR twin exists.

## Single Source of Truth & Canonical Tables

Never copy command tables, status legends, or JSON schemas across pages — link to the canonical section instead (marked with `{/* CANONICAL: link here, do not copy */}`):

| Subject | Canonical source |
|---|---|
| Command set data (12 keywords, syntax, flags, examples, ADB templates) | `docs/data/pseudo-commands.json` |
| Command prose & **Result Status Legend** | `pages/en/bulk-actions/pseudo-commands.mdx` |
| JSON config schema (`output-file`, `output-as-csv`, `timeout`, PAC, `run`) | `pages/en/bulk-actions/bulk-file-reference.mdx` |
| Bundled sample configs inventory & coverage | `scripts/config-files_bulk-actions/*.json` + `docs/data/sample-files.json` |
| Per-screen UI walkthroughs | `pages/en/available-features/<screen>.mdx` |
| Unit-test coverage | `pages/en/developers/bulk-actions.mdx#test-coverage` |

## Generated Blocks & Files

Do **not** hand-edit generated files or anything between `{/* BEGIN GENERATED: ... */}` and `{/* END GENERATED: ... */}` markers (MDX 2 requires `{/* ... */}` JSX comment syntax rather than `<!-- ... -->`):

- `docs/locales.ts` — route manifest per locale for `LocaleSwitcher`
- `pages/en/bulk-actions/sample-files-and-coverage.mdx` — `tree`, `coverage`, and `inventory` blocks
- `pages/en/bulk-actions/pseudo-commands.mdx` and `pages/fr/bulk-actions/pseudo-commands.mdx` — `keywords` table (WP7)
- `pages/en/bulk-actions/cheat-sheet.mdx` — entire file generated from `docs/data/pseudo-commands.json` (WP7)

Update the underlying source (`docs/data/*.json` or `scripts/config-files_bulk-actions/*.json`) and run `npm run gen` to regenerate.

## Adding a Feature Page or Sample Config

1. **New app screen:** add `<slug>.mdx` in both `pages/en/available-features/` and `pages/fr/available-features/`, add `<slug>` to both `_meta.js` files, update `index.mdx` in both locales, add the developer page under `pages/en/developers/`, and run `npm run gen`.
2. **New sample Bulk Actions config:** drop `blkacts_*.json` into `scripts/config-files_bulk-actions/`, add its `{ file, category, scenario, expected }` entry to `docs/data/sample-files.json`, and run `npm run gen`.

## Running Checks Locally

```bash
cd docs
npm ci

# Regenerate derived files & blocks (also runs automatically as predev/prebuild)
npm run gen

# Fail if generated files are stale, _meta.js has dead keys, or sample files are uncatalogued
npm run check

# Build static export with the GitHub Pages basePath
BASE_PATH=/ntp-dig-ping-more npm run build

# Optional: link-check the exported site under /ntp-dig-ping-more
mkdir -p /tmp/site && ln -sfn "$PWD/out" /tmp/site/ntp-dig-ping-more
npx --yes serve@14.2.6 /tmp/site -l 8080 &
npx --yes linkinator@8.1.0 http://127.0.0.1:8080/ntp-dig-ping-more/en/ --recurse --skip '^(?!http://127\.0\.0\.1:8080)'
npx --yes linkinator@8.1.0 http://127.0.0.1:8080/ntp-dig-ping-more/fr/ --recurse --skip '^(?!http://127\.0\.0\.1:8080)'
```

> **Note:** `publish-wiki.yml` and `scripts/workflows/docs-converter.py` are intentionally out of scope for the Nextra documentation pipeline.
