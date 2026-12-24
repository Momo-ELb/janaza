package be.janaza.app.domain.usecase

import be.janaza.app.domain.model.Contact
import be.janaza.app.domain.model.ContactCategory
import be.janaza.app.domain.model.ContactDirectory
import be.janaza.app.domain.model.Region
import java.text.Normalizer
import java.util.Locale
import javax.inject.Inject

data class ContactQuery(
    val text: String = "",
    val category: ContactCategory? = null,
    val country: String? = null,
    /** Région de la famille : ses contacts passent devant les autres, qui restent visibles. */
    val region: Region? = null,
)

class SearchContacts
    @Inject
    constructor() {
        operator fun invoke(
            directory: ContactDirectory,
            query: ContactQuery,
        ): List<Contact> {
            val words = simplify(query.text).split(' ').filter { it.isNotEmpty() }
            return directory.contacts
                .filter { query.category == null || it.category == query.category }
                .filter { query.country == null || it.country == query.country }
                .filter { contact ->
                    val text = searchableText(contact)
                    words.all { it in text }
                }.sortedBy { rank(it, query.region) }
        }

        /** Les urgences restent en tête ; ensuite les contacts nationaux ou de la région, puis les autres. */
        private fun rank(
            contact: Contact,
            region: Region?,
        ): Int =
            when {
                contact.category == ContactCategory.EMERGENCY -> 0
                region == null || contact.regions.isEmpty() || region in contact.regions -> 1
                else -> 2
            }

        private fun searchableText(contact: Contact): String =
            simplify(
                (contact.name.all + contact.city + contact.address.orEmpty() + contact.phones.map { it.number })
                    .joinToString(" "),
            )

        /** Minuscules, sans accents ni ponctuation : « liege » trouve « Liège ». */
        private fun simplify(text: String): String =
            Normalizer
                .normalize(text, Normalizer.Form.NFD)
                .replace(ACCENTS, "")
                .lowercase(Locale.ROOT)
                .replace(SEPARATORS, " ")
                .trim()

        private companion object {
            val ACCENTS = Regex("\\p{Mn}+")
            val SEPARATORS = Regex("[^\\p{L}\\p{N}+]+")
        }
    }
