package be.janaza.app.ui.common

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat

/** Chaque langue s'écrit dans sa propre langue, pour être reconnue par la personne qui en a besoin. */
enum class AppLanguage(
    val tag: String,
    val label: String,
) {
    FRENCH("fr", "Français"),
    DUTCH("nl", "Nederlands"),
    ENGLISH("en", "English"),
    ;

    /** Garde ce choix pour cette app seulement ; l'écran se recharge dans la nouvelle langue. */
    fun select() = AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))

    companion object {
        fun of(tag: String): AppLanguage = entries.firstOrNull { it.tag == tag } ?: FRENCH
    }
}
