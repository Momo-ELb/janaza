package be.janaza.app.domain.model

/** Texte du guide dans les langues de l'app. Le français sert de repli. */
data class LocalizedText(
    val fr: String,
    val nl: String,
    val en: String,
) {
    fun forLanguage(language: String): String =
        when (language) {
            "nl" -> nl
            "en" -> en
            else -> fr
        }

    val all: List<String> get() = listOf(fr, nl, en)
}
