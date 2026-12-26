# Contributing to Network Utilities Checker (NTP DIG PING MORE)

> 🇫🇷 **Version française :** [CONTRIBUTING.fr.md](./CONTRIBUTING.fr.md)  
> 📖 **Documentation site:** [mobilutils.github.io/ntp-dig-ping-more](https://mobilutils.github.io/ntp-dig-ping-more/)

Thank you for your interest in contributing to **Network Utilities Checker** (`io.github.mobilutils.ntp_dig_ping_more`)! Whether you are reporting a bug, improving documentation, adding a diagnostic flag, or building a new feature, these guidelines explain how we operate so your contribution lands smoothly.

---

## Table of Contents

- [Ways to Contribute & Issue Policy](#ways-to-contribute--issue-policy)
- [Core Product Principles](#core-product-principles)
- [Development Environment Setup](#development-environment-setup)
- [Branching, Commits & Pull Requests](#branching-commits--pull-requests)
- [Architecture & Coding Standards](#architecture--coding-standards)
- [API Compatibility, Lint & Testing](#api-compatibility-lint--testing)
- [Bilingual Localization (EN / FR) & MDM Parity](#bilingual-localization-en--fr--mdm-parity)
- [Documentation Pipeline (`docs/`)](#documentation-pipeline-docs)
- [AI-Assisted Contributions](#ai-assisted-contributions)
- [Release Process (Maintainers)](#release-process-maintainers)

---

## Ways to Contribute & Issue Policy

- **Bug reports & small fixes:** Feel free to open a Pull Request directly for clear bug fixes, lint/test fixes, or documentation improvements. When reporting a bug via [GitHub Issues](https://github.com/mobilutils/ntp-dig-ping-more/issues), include your Android version / API level, device model, app version, reproduction steps, and (when helpful) sanitized logs exported from **...More → App Logs** or **Settings → Diagnostics & Logging**.
- **New features & UX/CLI changes:** Please **open an issue first** to align on scope before investing significant implementation time—especially when adding new screens, Bulk Actions pseudo-commands or flags, Android permissions, or MDM Managed Configuration keys.
- **Security issues:** Please do **not** open public GitHub issues for security vulnerabilities. Report them privately by email to [ntp-dig-ping-more@googlegroups.com](mailto:ntp-dig-ping-more@googlegroups.com) with reproduction details, affected version, and impact so we can investigate and coordinate a fix before disclosure.

---

## Core Product Principles

Every change must preserve the guarantees our users and enterprise IT administrators rely on:

1. **100% Client-Side & Privacy-First:** No proprietary backend, no telemetry, no third-party analytics, crash-reporting, or ad SDKs. All diagnostic history, settings, presets, and rolling logs stay strictly on-device.
2. **Minimal Permissions & Graceful Degradation:** Never add location or invasive permissions. Existing optional runtime permissions (`READ_PHONE_STATE`) must remain strictly non-blocking when denied.
3. **API 26+ Compatibility (`minSdk = 26`, `targetSdk = 37`):** The app runs on Android 8.0 through Android 16+, including enterprise rugged devices and Android Enterprise Work Profiles. Guard every API 28+ / 29+ / 33+ call with explicit `Build.VERSION.SDK_INT` checks.
4. **Enterprise & Automation Parity:** Interactive tools, **Presets**, **Bulk Actions** JSON/CLI pseudo-commands, and **MDM Managed Configuration** (`app_restrictions.xml`) work together cohesively. When introducing a global network or tool setting, evaluate whether it also belongs in Bulk Actions flags and MDM restrictions.
5. **Log Sanitization:** Any diagnostic output written to `AppLogger` or exported via `LogExporter` must preserve automatic secret redaction (`Authorization`, `Proxy-Authorization`, `Cookie`, `Set-Cookie`, `X-Api-Key`, `X-Auth-Token`, inline URL credentials) and exclude hardware identifiers (IMEI/ICCID/serial).

---

## Development Environment Setup

### Prerequisites

- **Android Studio** (Hedgehog 2023.1.1 or newer; latest stable recommended)
- **JDK 17** (`compileOptions` targets Java 17; CI builds with Temurin JDK 17)
- **Android SDK** (compileSdk 37 / buildTools 36.0.0; emulator or physical device running API 26+)
- **Node.js 22+** & npm (only required when editing the Nextra documentation under `docs/`)

### Common Gradle Commands

```bash
# Build debug APK (outputs app-debug.apk with "-dev" versionNameSuffix)
./gradlew assembleDebug

# Install debug APK on a connected device or emulator
./gradlew installDebug

# Run Android Lint (must pass with zero NewApi or blocking errors)
./gradlew :app:lintDebug

# Run the full JVM unit test suite
./gradlew test

# Run a single unit test class
./gradlew testDebugUnitTest --tests "io.github.mobilutils.ntp_dig_ping_more.deviceinfo.SystemInfoRepositoryTest"

# Generate JaCoCo unit test coverage report (HTML + XML)
./gradlew jacocoUnitTestReport

# Run connected instrumented Compose UI tests (requires unlocked device/emulator)
./gradlew connectedDebugAndroidTest
```

> **Note on Release Signing:** `app/signing.properties` and `.keystore/my-release.keystore` are gitignored local files used only for local signed release builds (CI builds unsigned release artifacts and signs them via GitHub Secrets). Debug builds work out of the box without them.

---

## Branching, Commits & Pull Requests

### Branch Naming

Create a focused topic branch off `main` using one of our standard prefixes (referencing the issue number when applicable):

- `feat/<short-slug>-issue-<N>` — new feature or enhancement (e.g., `feat/custom-dns-server-issue-195`)
- `fix/<short-slug>-issue-<N>` — bug fix (e.g., `fix/private-dns-api-28-guard-issue-209`)
- `docs/<short-slug>` or `ghpages/<short-slug>` — documentation updates (note: pushing `docs/*` or `ghpages/*` branches to `origin` when `docs/**` or `scripts/config-files_bulk-actions/**` changed builds, link-checks, **and deploys** directly to GitHub Pages; `main` pushes do not auto-trigger Pages deploy, though `workflow_dispatch` is available)
- `ci/<short-slug>`, `chore/<short-slug>`, `test/<short-slug>` — CI pipelines, tooling scripts, or test-only improvements

### Commit Messages

We follow **Conventional Commits** with concise, imperative subjects and issue references:

```text
feat(settings): add custom DNS enable/disable toggle and MDM parity (closes #205)
fix(deviceinfo): guard Private DNS API 28+ call in SystemInfoRepository (closes #209)
test(androidTest): fix selector collisions and debounce wait in connected UI tests
docs(release-notes): add PR #230 link to v3.95.md
ci(docs): trigger GitHub Pages deploy on docs/* branches
```

### Pull Request Checklist

Before requesting a review or merging into `main`, verify that:

- [ ] `./gradlew assembleDebug :app:lintDebug test` passes cleanly.
- [ ] If Compose UI, navigation, or screen state changed, `./gradlew connectedDebugAndroidTest` passes on an emulator or physical device.
- [ ] Both English (`values/strings.xml`) and French (`values-fr/strings.xml`) string resources are updated for any user-visible text.
- [ ] Relevant documentation (`README.md`, `docs/pages/en/`, `docs/pages/fr/`, plus `docs/public/presets.schema.json` or `docs/data/*.json` if presets or Bulk Actions commands/samples changed) is updated and `npm --prefix docs run check` passes.
- [ ] The PR description links the related issue (`Closes #NNN`), summarizes **what** changed and **why**, and lists the verification steps run.

---

## Architecture & Coding Standards

- **Kotlin Style:** `kotlin.code.style=official` (enforced in `gradle.properties`), **4-space indentation** (no tabs), UTF-8, LF (`\n`) line endings.
- **Dependency Management:** Declare all library and plugin versions centrally in [`gradle/libs.versions.toml`](./gradle/libs.versions.toml). We do not use Hilt/Dagger; ViewModels use explicit constructor parameters (with sensible defaults or `ViewModelProvider.Factory` delegates) for straightforward unit testing.
- **MVVM Feature Slice:** Each tool follows a consistent structure:
  - `*Screen.kt` — Stateless/composable Material 3 UI collecting state from the ViewModel.
  - `*ViewModel.kt` — Exposes `StateFlow<*UiState>` (typically sealed states: `Idle`, `Loading`, `Success`, `Error`), emits user-facing messages via `UiText` (`UiText.Res`, `UiText.Plain`, `UiText.Joined`) rather than holding an Android `Context`, tracks coroutine `Job`s, and cancels active work in `onCleared()` or on user stop.
  - `*Repository.kt` — Executes all network, socket, process, or file I/O on `Dispatchers.IO`.
  - `*HistoryStore.kt` — Persists recent history via AndroidX Preferences `DataStore`, maintaining backward compatibility when evolving stored formats.
- **Shared Network & Diagnostic Infrastructure:**
  - **DNS & IP Family:** Route hostname resolution through `DnsResolutionHelper` / `dnsjava` (`SimpleResolver`) so global **IPv4 / IPv6 DNS resolution** (`NoAaaaRecordException` on missing `AAAA`) and **Custom DNS Server** (`--dns-server` > Bulk `"dns-server"` > Settings `dns_server` > System DNS, with strict failure and no silent fallback) behave identically across tools.
  - **Proxy PAC:** HTTP/TLS tools supporting PAC routing evaluate scripts via `ProxyResolver` and `AndroidXJsEngine` (`androidx.javascriptengine`), logging diagnostics through `ProxyPacLogger` (`LogCategory.PROXY`).
  - **Structured Logging & Redaction:** Record meaningful operational events and errors through `AppLogger` using the appropriate `LogCategory` and `LogLevel`, and route header/URL secret scrubbing through `SensitiveHeaderHelper`.
  - **Presets & Schema (`presets/`):** When adding tool flags or evolving preset/environment fields, keep `PresetModels`, `PresetJsonCodec`, `BulkPresetExpander` (`--preset <id>`), `docs/public/presets.schema.json`, and `docs/public/sample-presets.json` synchronized with backward-compatible JSON migration.
  - **Timeout Precedence:** Always respect `per-command -t` > `Bulk JSON "timeout"` > `App Settings timeout` (default `30s`).

---

## API Compatibility, Lint & Testing

### `minSdk 26` & Android 13+ Storage Rules

- **Guard Newer SDK Calls:** Unconditional calls to APIs introduced in Android 9+ (API 28+, such as `LinkProperties.getPrivateDnsServerName()`) fail `:app:lintDebug` (`NewApi`) and can throw `NoSuchMethodError` (an `Error`, not caught by `catch (e: Exception)`) on Android 8.0/8.1 devices. Extract a testable helper taking an explicit `sdkInt: Int = Build.VERSION.SDK_INT` parameter and unit-test boundary API levels (e.g., 26, 27, 28, 29+).
- **Scoped Storage & ADB Automation (API 33+):** On Android 13+, `READ_EXTERNAL_STORAGE` is not grantable and `/sdcard/` `file://` URIs fail with `EACCES`. Interactive imports/exports must use **SAF** or `FileProvider` (`cacheDir/exports/`). Headless ADB scripts push/pull via `run-as io.github.mobilutils.ntp_dig_ping_more` into private app storage and pass boolean extras with `--ez auto_run true` (never `--es`).

### Unit Tests (`app/src/test/`)

- Every bug fix or new feature must include unit tests covering happy paths, edge cases, and error states.
- Use **JUnit 4**, **MockK** (`mockk(relaxed = true)`), and **Kotlin Coroutines Test** (`runTest`, `StandardTestDispatcher`, `advanceUntilIdle()`).
- Follow a clean `@Before` setup → `@Test` scenarios → `@After` cleanup structure.

### Instrumented UI Tests (`app/src/androidTest/`)

- Write resilient Compose UI selectors that do **not** collide with pre-existing query history chips or ambient device state when executed on a real device, and account for coroutine debounce delays on search/filter inputs.
- Note that `ScreenshotCaptureAndroidTest` is excluded from standard `./gradlew connectedDebugAndroidTest` runs unless `-Pandroid.testInstrumentationRunnerArguments.captureScreenshots=true` is explicitly passed. When UI changes alter documented screens, refresh EN/FR docs and Play Store screenshots reproducibly (with System UI Demo Mode) via `./scripts/CAPTURE-SCREENSHOTS.sh` (supports `--lang fr`, `--only <filter>`, `--playstore-only`).

---

## Bilingual Localization (EN / FR) & MDM Parity

- **In-App Strings:** The app supports `System default`, `English`, and `Français`. Whenever you add or modify user-facing strings, update **both**:
  - [`app/src/main/res/values/strings.xml`](./app/src/main/res/values/strings.xml) (English)
  - [`app/src/main/res/values-fr/strings.xml`](./app/src/main/res/values-fr/strings.xml) (Français — remember to escape apostrophes as `\'` in Android XML resources)
- **MDM Managed Configuration:** If you add or change a managed restriction key:
  1. Update [`app/src/main/res/xml/app_restrictions.xml`](./app/src/main/res/xml/app_restrictions.xml) and localized title/description strings.
  2. Wire parsing and live broadcast updates in `ManagedConfigRepository` and `ShowMDMConfigurationsScreen`.
  3. Add unit tests verifying schema counts and restriction application.
  4. Sync the restriction key tables in `README.md` and `docs/pages/en/` (`mdm-managed-configuration-explained.mdx` and `developers/managed-configuration-mdm.mdx`).

---

## Documentation Pipeline (`docs/`)

Our documentation website is built with **Nextra 2 / Next.js 14** (`docs/`) and deployed to GitHub Pages. Full authoring rules live in [`docs/README.md`](./docs/README.md); keep these key rules in mind:

1. **Naming & Headings:** Use **kebab-case** slugs only (no spaces or parentheses), include `title` and `description` frontmatter on every `.mdx` page, and avoid numbered prefixes on section headings (`## Section Name`, not `## 1. Section Name`) so anchor URLs remain stable.
2. **EN / FR Parity & Architecture Separation:**
   - User-facing pages (`getting-started`, `available-features/*`, `bulk-actions/*`, `privacy-policy`, `contributing`) exist in both `docs/pages/en/` and `docs/pages/fr/` with matching slugs.
   - Deep internals, Kotlin class/method identifiers, and architecture diagrams belong **exclusively** under `docs/pages/en/developers/` (which is EN-only by design). Do not place Kotlin symbols in non-`developers/` pages.
3. **Generated Files & Blocks:** Never hand-edit `docs/locales.ts`, `docs/pages/en/bulk-actions/cheat-sheet.mdx`, or regions inside `{/* BEGIN GENERATED: ... */}` / `{/* END GENERATED: ... */}` markers. Instead, edit `docs/data/pseudo-commands.json`, `docs/data/sample-files.json`, or `scripts/config-files_bulk-actions/*.json` and run `npm --prefix docs run gen`.
4. **Verify Before Pushing:**
   ```bash
   npm --prefix docs ci
   npm --prefix docs run gen
   npm --prefix docs run check
   BASE_PATH=/ntp-dig-ping-more npm --prefix docs run build
   ```
   *(Tip: if you add or rename keys in `_meta.js` and the local sidebar looks stale, run `rm -rf docs/.next` before rebuilding so Nextra regenerates its cached page map.)*
   CI also runs `linkinator` across both `/en/` and `/fr/` exports to catch broken links or missing `_meta.js` entries.

---

## AI-Assisted Contributions

We welcome thoughtful use of AI coding assistants (as noted in our `README.md` acknowledgments), provided human engineering judgment remains firmly in the loop:

- **Human Review Required:** Read, understand, and verify every line of code, test, and prose before opening a PR. Never submit unverified or hallucinated flags, APIs, or documentation.
- **Fact-Based Docs & Notes:** Documentation and release notes must describe **only** what the code and diffs actually do.
- **Run the Checks:** Ensure `./gradlew assembleDebug :app:lintDebug test` (and `npm --prefix docs run check` when touching documentation) genuinely pass locally.
- **Focused Scope:** Keep PRs small, cohesive, and free of unrelated formatting churn or leftover scratch files.

---

## Release Process (Maintainers)

Releases are automated via `.github/workflows/release-build-and-sign-apk-aab.yml`:

1. Bump `versionCode` (+1) and `versionName` in [`app/build.gradle.kts`](./app/build.gradle.kts) (and update version badges/headers in `README.md` if applicable).
2. Copy [`release-notes/TEMPLATE.md`](./release-notes/TEMPLATE.md) to `release-notes/vX.YY.md`. Inspect every commit and PR since the previous tag using:
   ```bash
   git describe --tags --abbrev=0 HEAD^
   ```
   *(Note: tags use `v2.9`, `v3.0`, `v3.89`, `v3.95` formatting rather than strict 3-part SemVer—always use `git describe`, never lexical tag sorting.)*
3. Follow the rules in `release-notes/TEMPLATE.md`: concise factual English, no emojis in headings, imperative summary bullets with PR/issue links (`[#230](...)`), and explicit callouts for any `minSdk`/`targetSdk`, permission, or behavioral changes.
4. Include the version bump and `release-notes/vX.YY.md` in the release (or feature/fix) PR—updating the `[#NNN](...)` link in `release-notes/vX.YY.md` once the PR number is assigned—merge into `main`, and push the matching tag:
   ```bash
   git tag vX.YY && git push origin vX.YY
   ```
   GitHub Actions builds and signs `release-signed.apk` and `release-signed.aab` natively via AGP using `RELEASE_*` environment variables populated from the repository secrets (`KEYSTORE_BASE64`, `KEY_STORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`), then publishes the GitHub Release from `release-notes/vX.YY.md`. Never rewrite or recreate published tags.
