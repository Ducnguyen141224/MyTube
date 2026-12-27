package com.mytube.tv.i18n

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

/**
 * Runtime locale-aware string resolver backed strictly by Android R.string resources
 * generated from shared/i18n/{en,vi}.json. Enables instant Vietnamese <-> English switching
 * without recreating the Activity or leaking hardcoded strings into UI code.
 */
class TvStrings(
    private val localizedContext: Context,
    val isVietnamese: Boolean,
) {
    fun get(key: String, vararg args: Any): String {
        val resId = GeneratedI18n.keyToResId[key]
        val template = if (resId != null) {
            runCatching { localizedContext.getString(resId) }.getOrDefault(key)
        } else {
            key
        }
        return formatTemplate(template, args)
    }

    companion object {
        fun formatTemplate(template: String, args: Array<out Any>): String {
            if (args.isEmpty()) return template
            var out = template
            args.forEachIndexed { index, arg ->
                out = out.replace("{$index}", arg.toString())
            }
            return out
        }

        fun resolveLocale(languagePref: String): Locale = when (languagePref.lowercase()) {
            "vi" -> Locale.forLanguageTag("vi")
            "en" -> Locale.ENGLISH
            else -> Locale.getDefault()
        }
    }
}

val LocalTvStrings = staticCompositionLocalOf<TvStrings> {
    error("LocalTvStrings not provided — wrap content in ProvideTvStrings")
}

@Composable
fun ProvideTvStrings(
    languagePref: String,
    content: @Composable () -> Unit,
) {
    val baseContext = LocalContext.current
    val currentConfig = LocalConfiguration.current
    val strings = remember(baseContext, currentConfig, languagePref) {
        val locale = TvStrings.resolveLocale(languagePref)
        val config = Configuration(currentConfig).apply {
            setLocale(locale)
        }
        val localized = baseContext.createConfigurationContext(config)
        TvStrings(localizedContext = localized, isVietnamese = locale.language.startsWith("vi"))
    }
    CompositionLocalProvider(LocalTvStrings provides strings, content = content)
}

@Composable
@ReadOnlyComposable
fun tr(key: String, vararg args: Any): String = LocalTvStrings.current.get(key, *args)
