package io.github.mobilutils.ntp_dig_ping_more.settings

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import io.github.mobilutils.ntp_dig_ping_more.R
import java.util.Locale

/**
 * User-selectable application UI languages.
 */
enum class AppLanguage(
    val storageValue: String,
    val languageTag: String?,
    @param:StringRes val labelResId: Int,
) {
    SYSTEM("system", null, R.string.settings_language_system),
    ENGLISH("en", "en", R.string.settings_language_english),
    FRENCH("fr", "fr", R.string.settings_language_french);

    companion object {
        val Default: AppLanguage = SYSTEM

        fun fromStorageValue(raw: String?): AppLanguage =
            when (raw?.lowercase(Locale.US)?.trim()) {
                "en", "english" -> ENGLISH
                "fr", "french", "français" -> FRENCH
                else -> SYSTEM
            }

        fun fromLocaleTag(tag: String?): AppLanguage {
            val normalized = tag?.lowercase(Locale.US)?.trim().orEmpty()
            return when {
                normalized.startsWith("fr") -> FRENCH
                normalized.startsWith("en") -> ENGLISH
                else -> SYSTEM
            }
        }
    }
}

/**
 * Manages synchronous locale caching (`SharedPreferences`) for [android.app.Activity.attachBaseContext],
 * in-process [Locale] defaults, and Android 13+ [LocaleManager] synchronization.
 */
object AppLanguageManager {

    private const val PREFS_NAME = "app_language_cache"
    private const val PREF_KEY = "app_language"

    @Volatile
    private var initialSystemLocale: Locale? = null

    /**
     * Reads the persisted [AppLanguage] preference synchronously.
     * On API 33+, honors [LocaleManager.getApplicationLocales] if available so changes made in
     * Android System Settings stay in sync.
     */
    fun readEffectiveLanguage(context: Context): AppLanguage {
        val systemAppLocale = readSystemAppLocale(context)
        if (systemAppLocale != null) {
            return systemAppLocale
        }
        return readCachedLanguage(context)
    }

    /**
     * Reads the synchronous SharedPreferences cache only.
     */
    fun readCachedLanguage(context: Context): AppLanguage {
        val raw = runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(PREF_KEY, null)
        }.getOrNull()
        return AppLanguage.fromStorageValue(raw)
    }

    /**
     * Synchronously caches [language] and pushes it to Android 13+ [LocaleManager] when available.
     *
     * @return `true` if [LocaleManager.setApplicationLocales] was invoked cleanly on API 33+.
     */
    fun applyLanguage(context: Context, language: AppLanguage): Boolean {
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_KEY, language.storageValue)
                .commit()
        }

        val targetLocale = resolveTargetLocale(language, fallback = initialSystemLocale ?: Locale.getDefault())
        Locale.setDefault(targetLocale)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return runCatching {
                val lm = context.getSystemService(LocaleManager::class.java) ?: return false
                val desired = if (language.languageTag != null) {
                    LocaleList.forLanguageTags(language.languageTag)
                } else {
                    LocaleList.getEmptyLocaleList()
                }
                if (lm.applicationLocales != desired) {
                    lm.applicationLocales = desired
                }
                true
            }.getOrDefault(false)
        }
        return false
    }

    /**
     * Wraps [baseContext] with the configured locale configuration for `Activity.attachBaseContext`.
     */
    fun wrapContext(
        baseContext: Context,
        localizedConfigFactory: (Configuration, Locale) -> Configuration = { baseConfig, targetLocale ->
            Configuration(baseConfig).apply {
                setLocale(targetLocale)
                setLayoutDirection(targetLocale)
            }
        },
    ): Context {
        if (initialSystemLocale == null) {
            val baseLocale = runCatching {
                baseContext.resources.configuration.locales.let { list ->
                    if (!list.isEmpty) list[0] else null
                }
            }.getOrNull() ?: Locale.getDefault()
            initialSystemLocale = baseLocale
        }

        val effective = readEffectiveLanguage(baseContext)
        val targetLocale = resolveTargetLocale(effective, fallback = initialSystemLocale ?: Locale.getDefault())
        Locale.setDefault(targetLocale)

        if (effective == AppLanguage.SYSTEM) {
            return baseContext
        }

        val config = localizedConfigFactory(baseContext.resources.configuration, targetLocale)
        return baseContext.createConfigurationContext(config)
    }

    internal fun resolveTargetLocale(language: AppLanguage, fallback: Locale): Locale = when (language) {
        AppLanguage.SYSTEM -> fallback
        AppLanguage.ENGLISH -> Locale.ENGLISH
        AppLanguage.FRENCH -> Locale.FRENCH
    }

    internal fun readSystemAppLocale(context: Context): AppLanguage? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return runCatching {
            val lm = context.getSystemService(LocaleManager::class.java) ?: return null
            val locales = lm.applicationLocales
            if (locales.isEmpty) AppLanguage.SYSTEM else AppLanguage.fromLocaleTag(locales[0]?.toLanguageTag())
        }.getOrNull()
    }
}
