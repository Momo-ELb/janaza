package be.mazipro.janaza.content.rules

import be.mazipro.janaza.content.Language
import be.mazipro.janaza.content.LocalizedText
import be.mazipro.janaza.content.Translation
import be.mazipro.janaza.content.TranslationStatus
import be.mazipro.janaza.content.view.Text

// Rule S3 of M2-12 (ADR 0008, amendment of 2026-10-29 of ADR 0006, point 7): only a reviewed translation is served, in
// every environment; anything else falls back to the French source. The text says which language it is in.

/**
 * S3: [text] in [lang]. FR is the source; another language is served when its translation is `relu` (reviewed), and the
 * FR source otherwise: `a_relire` and `a_traduire` are never served. The result carries the language actually served.
 */
fun localize(
    text: LocalizedText,
    lang: Language,
): Text {
    val reviewed = text.translation(lang)?.takeIf { it.status == TranslationStatus.REVIEWED }?.text
    return if (reviewed == null) Text(text.fr, Language.FR) else Text(reviewed, lang)
}

/** The translation of [lang], null for FR, the source. */
private fun LocalizedText.translation(lang: Language): Translation? = mapOf(Language.NL to nl, Language.AR to ar, Language.TR to tr)[lang]
