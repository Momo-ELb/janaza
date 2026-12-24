package be.janaza.app.domain.model

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** Coupé tant que la personne ne l'active pas. */
    val crashReports: Boolean = false,
)
