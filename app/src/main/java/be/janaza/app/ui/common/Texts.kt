package be.janaza.app.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import be.janaza.app.R
import be.janaza.app.domain.model.LocalizedText
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Langue des textes d'interface réellement affichés. Le contenu du guide suit la même, même quand Android a dû
 * choisir une langue de repli.
 */
@Composable
@ReadOnlyComposable
fun contentLanguage(): String = stringResource(R.string.content_language)

@Composable
@ReadOnlyComposable
fun LocalizedText.text(): String = forLanguage(contentLanguage())

@Composable
fun longDate(date: LocalDate): String {
    val language = contentLanguage()
    return remember(date, language) {
        DateTimeFormatter
            .ofLocalizedDate(FormatStyle.LONG)
            .withLocale(Locale.forLanguageTag("$language-BE"))
            .format(date)
    }
}
