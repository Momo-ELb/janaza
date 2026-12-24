package be.janaza.app.domain.model

import java.time.LocalDate

enum class ContactCategory { EMERGENCY, CONSULATE, CEMETERY, SUPPORT }

data class Phone(
    val number: String,
    val label: LocalizedText? = null,
)

data class Contact(
    val id: String,
    val category: ContactCategory,
    val name: LocalizedText,
    val city: String = "",
    val regions: Set<Region> = emptySet(),
    val country: String? = null,
    val address: String? = null,
    val phones: List<Phone> = emptyList(),
    val email: String? = null,
    val website: String? = null,
    val note: LocalizedText? = null,
    /** Faux quand aucune source officielle récente ne confirme les coordonnées. */
    val confirmed: Boolean = false,
    val sourceIds: List<String> = emptyList(),
)

data class ContactDirectory(
    val verifiedOn: LocalDate,
    val contacts: List<Contact>,
) {
    fun find(id: String): Contact? = contacts.firstOrNull { it.id == id }
}
