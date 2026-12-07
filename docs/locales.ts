// GENERATED FILE — do not edit. Run `npm run gen` (or any build) to regenerate.
// Source: scripts/gen-docs-data.mjs — lists the routes that exist in each locale.

export const locales = ['en', 'fr'] as const
export type Locale = (typeof locales)[number]

/** Routes relative to the locale root ("/" = locale home). */
export const routes: Record<Locale, string[]> = {
  en: [
    '/',
    '/available-features',
    '/bulk-actions',
    '/bulk-actions/bulk-actions-create-use-jsonconfig',
    '/bulk-actions/bulk-file-reference',
    '/bulk-actions/pseudo-commands',
    '/bulk-actions/sample-files-and-coverage',
    '/developers',
    '/developers/app-logs',
    '/developers/bulk-actions',
    '/developers/curl',
    '/developers/dig',
    '/developers/google-time-sync',
    '/developers/lan-scan',
    '/developers/managed-configuration-mdm',
    '/developers/more-menu',
    '/developers/ntp-client',
    '/developers/overview',
    '/developers/ping',
    '/developers/port-scan',
    '/developers/settings',
    '/developers/tests/automated-testing-guide',
    '/developers/tests/jacoco-setup',
    '/developers/tests/test-managed-configuration-mdm',
    '/developers/tests/walkthrough-android-11-realdevice-zebra-tc57-workprofile-setup-run',
    '/developers/tests/walkthrough-android-11-workprofile-setup-run',
    '/developers/tests/walkthrough-android-13-workprofile-setup-run',
    '/developers/tests/walkthrough-android-15-workprofile-setup-run',
    '/developers/tests/walkthrough-android-16-realdevice-samsung-workprofile-setup-run',
    '/developers/tests/walkthrough-android-16-workprofile-setup-run',
    '/developers/tests/walkthrough-android-7-realdevice-samsung-xcover4-workprofile-setup-run',
    '/developers/tests/walkthrough-android-9-realdevice-samsung-workprofile-setup-run',
    '/developers/tests/walkthrough-android-9-workprofile-setup-run',
    '/developers/traceroute',
    '/getting-started',
    '/mdm-managed-configuration-explained',
    '/privacy-policy',
  ],
  fr: [
    '/',
    '/available-features',
    '/bulk-actions',
    '/bulk-actions/bulk-actions-create-use-jsonconfig',
    '/bulk-actions/bulk-file-reference',
    '/bulk-actions/pseudo-commands',
    '/bulk-actions/sample-files-and-coverage',
    '/getting-started',
    '/privacy-policy',
  ],
}
