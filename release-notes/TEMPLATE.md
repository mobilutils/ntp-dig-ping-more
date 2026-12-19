# Release Notes Template

Copy this template to `release-notes/<tag>.md` (for example, `release-notes/v3.90.md`) and replace placeholders with verified facts from the git diff, commits, PRs, and issues since the previous tag (`git describe --tags --abbrev=0 <ref>^`).

---

```markdown
**Network Utilities Checker vX.YY** (versionCode NN)

Changes since vX.ZZ:
- Add / Fix / Improve / Upgrade / Remove ... ([#PR](https://github.com/mobilutils/ntp-dig-ping-more/pull/PR))
- Group related commits; drop merge commits, "wip", and typo commits (fold into "Various technical fixes" if applicable).

---

# Highlights

## <Feature or fix name>
1–3 short paragraphs per user-visible change: what it is and why it matters.
Include a code block where useful (Bulk Actions JSON, pseudo-commands like `curl --resolve`, ADB snippets, MDM restriction keys). Link docs/ pages or PRs.
State changes to minSdk/targetSdk, permissions, or behaviour explicitly.

---

# Install
- [Google Play](https://play.google.com/store/apps/details?id=io.github.mobilutils.ntp_dig_ping_more)
- `release-signed.apk` — signed release APK for sideloading
- `release-signed.aab` — signed release Android App Bundle for Google Play upload
```

## Rules

- State only what diffs, commits, PRs, and issues support. Never invent features or behavior. If unsure, verify or flag it instead of guessing.
- Use neutral, concise English.
- No emojis in headings.
- Use imperative one-liners (`Add`, `Fix`, `Improve`, `Upgrade`, `Remove`) in the summary list with PR/issue links like `([#123](url))`.
- For patch-size releases, include one short highlight; for larger releases, include several.
- Find the previous tag with `git describe --tags --abbrev=0 <ref>^` (tags are not semver — do not rely on sorting tag names).
- Do not edit, recreate, or backfill existing releases or tags.
