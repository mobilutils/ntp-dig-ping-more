package io.github.mobilutils.ntp_dig_ping_more.settings

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.Locale

class AppLanguageTest {

    @Test
    fun `fromStorageValue and fromLocaleTag map en, fr, and fallback to SYSTEM`() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromStorageValue(null))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromStorageValue("system"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromStorageValue("en"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromStorageValue("English"))
        assertEquals(AppLanguage.FRENCH, AppLanguage.fromStorageValue("fr"))
        assertEquals(AppLanguage.FRENCH, AppLanguage.fromStorageValue("Français"))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromStorageValue("es"))

        assertEquals(AppLanguage.FRENCH, AppLanguage.fromLocaleTag("fr-FR"))
        assertEquals(AppLanguage.FRENCH, AppLanguage.fromLocaleTag("fr"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromLocaleTag("en-US"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromLocaleTag("en"))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLocaleTag("de-DE"))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLocaleTag(null))
    }

    @Test
    fun `resolveTargetLocale returns ENGLISH, FRENCH, or fallback for SYSTEM`() {
        val fallback = Locale.GERMAN
        assertSame(fallback, AppLanguageManager.resolveTargetLocale(AppLanguage.SYSTEM, fallback))
        assertEquals(Locale.ENGLISH, AppLanguageManager.resolveTargetLocale(AppLanguage.ENGLISH, fallback))
        assertEquals(Locale.FRENCH, AppLanguageManager.resolveTargetLocale(AppLanguage.FRENCH, fallback))
    }

    @Test
    fun `applyLanguage and readCachedLanguage persist in SharedPreferences`() {
        val prevDefault = Locale.getDefault()
        try {
            val stored = mutableMapOf<String, String?>()
            val editor = mockk<SharedPreferences.Editor>(relaxed = true) {
                every { putString(any(), any()) } answers {
                    stored[firstArg()] = secondArg()
                    this@mockk
                }
                every { commit() } returns true
            }
            val prefs = mockk<SharedPreferences> {
                every { edit() } returns editor
                every { getString(any(), any()) } answers { stored[firstArg()] ?: secondArg() }
            }
            val ctx = mockk<Context>(relaxed = true) {
                every { getSharedPreferences("app_language_cache", Context.MODE_PRIVATE) } returns prefs
                every { getSystemService(any<Class<Any>>()) } returns null
            }

            AppLanguageManager.applyLanguage(ctx, AppLanguage.FRENCH)
            assertEquals(AppLanguage.FRENCH, AppLanguageManager.readCachedLanguage(ctx))
            assertEquals("fr", Locale.getDefault().language)

            AppLanguageManager.applyLanguage(ctx, AppLanguage.ENGLISH)
            assertEquals(AppLanguage.ENGLISH, AppLanguageManager.readCachedLanguage(ctx))
            assertEquals("en", Locale.getDefault().language)

            AppLanguageManager.applyLanguage(ctx, AppLanguage.SYSTEM)
            assertEquals(AppLanguage.SYSTEM, AppLanguageManager.readCachedLanguage(ctx))
        } finally {
            Locale.setDefault(prevDefault)
        }
    }

    @Test
    fun `wrapContext returns baseContext on SYSTEM and creates configuration context when overridden`() {
        val prevDefault = Locale.getDefault()
        try {
            val baseConfig = mockk<Configuration>(relaxed = true)
            val overrideConfig = mockk<Configuration>(relaxed = true)
            val resources = mockk<Resources> {
                every { configuration } returns baseConfig
            }
            val localizedContext = mockk<Context>()
            val stored = mutableMapOf<String, String?>("app_language" to "system")
            val prefs = mockk<SharedPreferences> {
                every { getString("app_language", null) } answers { stored["app_language"] }
            }
            val baseContext = mockk<Context>(relaxed = true) {
                every { getSharedPreferences("app_language_cache", Context.MODE_PRIVATE) } returns prefs
                every { getSystemService(any<Class<Any>>()) } returns null
                every { this@mockk.resources } returns resources
                every { createConfigurationContext(overrideConfig) } returns localizedContext
            }

            // SYSTEM returns baseContext directly without creating a new configuration context
            assertSame(baseContext, AppLanguageManager.wrapContext(baseContext))
            verify(exactly = 0) { baseContext.createConfigurationContext(any()) }

            // FRENCH builds localized configuration context and updates Locale.setDefault
            stored["app_language"] = "fr"
            var requestedLocale: Locale? = null
            val wrapped = AppLanguageManager.wrapContext(baseContext) { _, locale ->
                requestedLocale = locale
                overrideConfig
            }
            assertSame(localizedContext, wrapped)
            assertEquals(Locale.FRENCH, requestedLocale)
            assertEquals("fr", Locale.getDefault().language)
            verify(exactly = 1) { baseContext.createConfigurationContext(overrideConfig) }
        } finally {
            Locale.setDefault(prevDefault)
        }
    }
}
