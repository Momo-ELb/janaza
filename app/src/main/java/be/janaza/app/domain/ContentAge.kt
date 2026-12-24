package be.janaza.app.domain

import java.time.LocalDate

/** Le contenu est embarqué : au-delà de six mois, l'écran demande de vérifier par téléphone. */
object ContentAge {
    private const val FRESH_MONTHS = 6L

    fun isOld(
        verifiedOn: LocalDate,
        today: LocalDate,
    ): Boolean = verifiedOn.plusMonths(FRESH_MONTHS).isBefore(today)
}
