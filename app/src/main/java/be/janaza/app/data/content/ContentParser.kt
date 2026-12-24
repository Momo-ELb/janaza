package be.janaza.app.data.content

import be.janaza.app.domain.model.BurialPlan
import be.janaza.app.domain.model.Condition
import be.janaza.app.domain.model.ConditionalText
import be.janaza.app.domain.model.Contact
import be.janaza.app.domain.model.ContactCategory
import be.janaza.app.domain.model.ContactDirectory
import be.janaza.app.domain.model.DeathPlace
import be.janaza.app.domain.model.DocumentKind
import be.janaza.app.domain.model.GuideContent
import be.janaza.app.domain.model.GuideDocument
import be.janaza.app.domain.model.GuideStep
import be.janaza.app.domain.model.LocalizedText
import be.janaza.app.domain.model.NearbyPlace
import be.janaza.app.domain.model.Phase
import be.janaza.app.domain.model.Phone
import be.janaza.app.domain.model.Region
import be.janaza.app.domain.model.Source
import be.janaza.app.domain.model.StepAction
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate

/** Lit les fichiers de `assets/content`. Strict : une clé inconnue est une faute de frappe, pas une nouveauté. */
object ContentParser {
    private const val FORMAT_VERSION = 1
    private val json = Json

    fun parseGuide(text: String): GuideContent {
        val file = json.decodeFromString<GuideFile>(text)
        checkVersion(file.formatVersion)
        return GuideContent(
            verifiedOn = LocalDate.parse(file.verifiedOn),
            sources = file.sources.map { Source(it.id, it.label, it.url) },
            documents = file.documents.map { GuideDocument(it.id, it.kind, it.title.toDomain(), it.hint.toDomain()) },
            steps = file.steps.map { it.toDomain() },
        )
    }

    fun parseContacts(text: String): ContactDirectory {
        val file = json.decodeFromString<ContactFile>(text)
        checkVersion(file.formatVersion)
        return ContactDirectory(LocalDate.parse(file.verifiedOn), file.contacts.map { it.toDomain() })
    }

    private fun checkVersion(version: Int) = require(version == FORMAT_VERSION) { "Format de contenu inconnu : $version" }
}

@Serializable
private data class GuideFile(
    val formatVersion: Int,
    val verifiedOn: String,
    val sources: List<SourceDto>,
    val documents: List<DocumentDto>,
    val steps: List<StepDto>,
)

@Serializable
private data class ContactFile(
    val formatVersion: Int,
    val verifiedOn: String,
    val contacts: List<ContactDto>,
)

@Serializable
private data class TextDto(
    val fr: String,
    val nl: String,
    val en: String,
) {
    fun toDomain() = LocalizedText(fr, nl, en)
}

@Serializable
private data class SourceDto(
    val id: String,
    val label: String,
    val url: String,
)

@Serializable
private data class DocumentDto(
    val id: String,
    val kind: DocumentKind,
    val title: TextDto,
    val hint: TextDto,
)

@Serializable
private data class ConditionDto(
    val places: Set<DeathPlace> = emptySet(),
    val regions: Set<Region> = emptySet(),
    val burials: Set<BurialPlan> = emptySet(),
) {
    fun toDomain() = Condition(places, regions, burials)
}

@Serializable
private data class LineDto(
    val text: TextDto,
    @SerialName("when") val condition: ConditionDto = ConditionDto(),
) {
    fun toDomain() = ConditionalText(text.toDomain(), condition.toDomain())
}

@Serializable
private sealed interface ActionDto {
    fun toDomain(): StepAction

    @Serializable
    @SerialName("CALL")
    data class Call(
        val contact: String,
    ) : ActionDto {
        override fun toDomain() = StepAction.Call(contact)
    }

    @Serializable
    @SerialName("NEARBY")
    data class Nearby(
        val place: NearbyPlace,
    ) : ActionDto {
        override fun toDomain() = StepAction.Nearby(place)
    }

    @Serializable
    @SerialName("CONTACTS")
    data class Contacts(
        val category: ContactCategory,
        val country: String? = null,
    ) : ActionDto {
        override fun toDomain() = StepAction.OpenContacts(category, country)
    }

    @Serializable
    @SerialName("WEBSITE")
    data class Website(
        val source: String,
    ) : ActionDto {
        override fun toDomain() = StepAction.OpenSource(source)
    }

    @Serializable
    @SerialName("CHANGE_SITUATION")
    data object ChangeSituation : ActionDto {
        override fun toDomain() = StepAction.ChangeSituation
    }
}

@Serializable
private data class StepDto(
    val id: String,
    val phase: Phase,
    val title: TextDto,
    val summary: TextDto,
    val howTo: List<LineDto>,
    @SerialName("when") val condition: ConditionDto = ConditionDto(),
    val actions: List<ActionDto> = emptyList(),
    val documents: List<String> = emptyList(),
    val goodToKnow: List<LineDto> = emptyList(),
    val sources: List<String> = emptyList(),
    val practicalAdvice: Boolean = false,
) {
    fun toDomain() =
        GuideStep(
            id = id,
            phase = phase,
            title = title.toDomain(),
            summary = summary.toDomain(),
            howTo = howTo.map { it.toDomain() },
            condition = condition.toDomain(),
            documentIds = documents,
            actions = actions.map { it.toDomain() },
            goodToKnow = goodToKnow.map { it.toDomain() },
            sourceIds = sources,
            practicalAdvice = practicalAdvice,
        )
}

@Serializable
private data class PhoneDto(
    val number: String,
    val label: TextDto? = null,
)

@Serializable
private data class ContactDto(
    val id: String,
    val category: ContactCategory,
    val name: TextDto,
    val city: String,
    val regions: Set<Region> = emptySet(),
    val country: String? = null,
    val address: String? = null,
    val phones: List<PhoneDto>,
    val email: String? = null,
    val website: String? = null,
    val note: TextDto? = null,
    val confirmed: Boolean,
    val sources: List<String>,
) {
    fun toDomain() =
        Contact(
            id = id,
            category = category,
            name = name.toDomain(),
            city = city,
            regions = regions,
            country = country,
            address = address,
            phones = phones.map { Phone(it.number, it.label?.toDomain()) },
            email = email,
            website = website,
            note = note?.toDomain(),
            confirmed = confirmed,
            sourceIds = sources,
        )
}
