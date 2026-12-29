package com.customcamera.app.settings

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

/** In-app language override stored in [AppSettings] and applied through AppCompat. */
object AppLanguage {
    const val SYSTEM = "system"
    const val ZH_CN = "zh-CN"
    const val EN = "en"

    private fun localesFor(tag: String): LocaleListCompat = when (tag) {
        SYSTEM -> LocaleListCompat.getEmptyLocaleList()
        else -> LocaleListCompat.forLanguageTags(tag)
    }

    /** Re-applies the saved choice at startup so it survives process restarts. */
    fun apply(context: Context) {
        val wanted = localesFor(AppSettings(context).language)
        if (AppCompatDelegate.getApplicationLocales() != wanted) {
            AppCompatDelegate.setApplicationLocales(wanted)
        }
    }

    fun set(context: Context, tag: String) {
        AppSettings(context).language = tag
        AppCompatDelegate.setApplicationLocales(localesFor(tag))
    }

    /** Effective language tag (e.g. "zh" or "en") after resolving the "system" option. */
    fun currentLanguage(context: Context): String {
        val override = AppCompatDelegate.getApplicationLocales()
        val locale = if (override.size() > 0) override[0] else context.resources.configuration.locales[0]
        return locale?.language?.takeIf { it.isNotBlank() }
            ?: Locale.getDefault().language.takeIf { it.isNotBlank() }
            ?: "en"
    }
}
