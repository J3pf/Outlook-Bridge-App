package dev.j3pf.outlookbridge.i18n

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

object AppLocale {
    const val SPANISH = "es"
    const val ENGLISH = "en"

    fun normalize(languageTag: String?): String = when (languageTag?.lowercase()) {
        ENGLISH -> ENGLISH
        else -> SPANISH
    }
}

fun Context.localizedFor(languageTag: String?): Context {
    val normalized = AppLocale.normalize(languageTag)
    val locale = Locale.forLanguageTag(normalized)
    val config = Configuration(resources.configuration).apply {
        setLocale(locale)
    }
    return createConfigurationContext(config)
}
