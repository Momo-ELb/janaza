package be.mazipro.janaza.directory

import be.mazipro.janaza.BRUSSELS
import be.mazipro.janaza.api.CursorPagination
import be.mazipro.janaza.api.NotFoundException
import be.mazipro.janaza.content.ContentKeysRepository
import be.mazipro.janaza.content.Language
import be.mazipro.janaza.content.LocalizedText
import be.mazipro.janaza.content.Phone
import be.mazipro.janaza.content.Source
import be.mazipro.janaza.content.SourcedDocuments
import be.mazipro.janaza.content.SourcedText
import be.mazipro.janaza.content.modelMapper
import be.mazipro.janaza.content.rules.AnswerBuilder
import be.mazipro.janaza.content.rules.brusselsToday
import be.mazipro.janaza.reference.CommuneRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.core.type.TypeReference
import java.time.Clock
import java.util.UUID
import kotlin.math.roundToLong

// GET /api/v1/organizations and GET /api/v1/cemeteries (M2-13): the repositories load the rows, content.rules serves
// their texts (S3), their freshness (S5) and their call targets (S9).

/** The localized texts of an organization imported from content/ (organization.details), as in the YAML. */
data class OrganizationDetails(
    val note: LocalizedText? = null,
    val jurisdiction: SourcedText? = null,
    val documents: SourcedDocuments? = null,
)

private val PHONES = object : TypeReference<List<Phone>>() {}
private val SOURCES = object : TypeReference<List<Source>>() {}

/** The phones of a JSON column, as the content schema writes them; the hours stay as given, in their time zone. */
private fun phones(json: String): List<PhoneView> =
    modelMapper.readValue(json, PHONES).map {
        PhoneView(it.number, it.label, it.alwaysOpen == true, it.hours, it.timeZone ?: BRUSSELS.id)
    }

private fun sources(json: String?): List<Source> = json?.let { modelMapper.readValue(it, SOURCES) }.orEmpty()

/** A distance to show: to the decimetre. The cursor keeps the exact value. */
private fun Double.toDecimetres(): Double = (this * DECIMETRES_PER_METRE).roundToLong() / DECIMETRES_PER_METRE

private const val DECIMETRES_PER_METRE = 10.0

/** S9: logs the call target keys that no active entry has; impossible after a valid import, and the keys are public. */
private fun AnswerBuilder.logMissingKeys(entry: String) {
    missingKeys.forEach { log.warn("{}: no active directory entry has the call target key {}", entry, it) }
}

private val log = LoggerFactory.getLogger("be.mazipro.janaza.directory.DirectoryServices")

@Service
class OrganizationService(
    private val repository: OrganizationRepository,
    private val keys: ContentKeysRepository,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun search(params: OrganizationSearchParams): OrganizationPage {
        val query = params.toQuery()
        val rows = repository.search(query)
        val page = rows.take(query.limit)
        val hasMore = rows.size > query.limit
        val answer = answer(query.lang)
        return OrganizationPage(
            data = page.map { view(it, answer) },
            pagination = CursorPagination(nextCursor = if (hasMore) page.last().cursor(query.origin).encode() else null, hasMore = hasMore),
        ).also { answer.logMissingKeys("Organizations") }
    }

    @Transactional(readOnly = true)
    fun detail(
        id: UUID,
        lang: Language,
    ): OrganizationView {
        val row = repository.find(id) ?: throw NotFoundException("No organization with this id")
        val answer = answer(lang)
        return view(row, answer).also { answer.logMissingKeys("Organization") }
    }

    private fun answer(lang: Language) = AnswerBuilder(lang, brusselsToday(clock), keys.activeKeys())

    private fun view(
        row: OrganizationRow,
        answer: AnswerBuilder,
    ): OrganizationView {
        val details = row.details?.let { modelMapper.readValue(it, OrganizationDetails::class.java) }
        return OrganizationView(
            id = row.id,
            key = row.contentKey,
            type = row.type,
            name = row.name,
            nameNl = row.nameNl,
            address = row.address,
            commune = row.commune,
            region = row.region,
            location = row.location,
            distanceM = row.distanceMeters?.toDecimetres(),
            languages = row.languages,
            phones = phones(row.phones),
            email = row.email,
            website = row.website,
            onCall = row.onCall,
            washingRoom = row.washingRoom,
            services = row.services,
            repatriationCountries = row.repatriationCountries,
            serviceRegions = row.serviceRegions,
            country = row.country,
            jurisdiction = details?.jurisdiction?.let { answer.sourcedText(it) },
            documents = details?.documents?.let { answer.sourcedDocuments(it) },
            note = details?.note?.let { answer.text(it) },
            sources = sources(row.sources),
            verifiedAt = row.verifiedAt,
            stale = answer.stale(row.verifiedAt),
        )
    }
}

@Service
class CemeteryService(
    private val repository: CemeteryRepository,
    private val communes: CommuneRepository,
    private val keys: ContentKeysRepository,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun search(params: CemeterySearchParams): CemeteryPage {
        val query = params.toQuery()
        val rows = repository.search(query)
        val page = rows.take(query.limit)
        val hasMore = rows.size > query.limit
        val answer = answer(query.lang)
        val communeRefs = communeRefs()
        return CemeteryPage(
            data = page.map { view(it, answer, communeRefs) },
            pagination = CursorPagination(nextCursor = if (hasMore) page.last().cursor(query.origin).encode() else null, hasMore = hasMore),
        )
    }

    @Transactional(readOnly = true)
    fun detail(
        key: String,
        lang: Language,
    ): CemeteryView {
        val row = repository.find(key) ?: throw NotFoundException("No cemetery with this key")
        return view(row, answer(lang), communeRefs())
    }

    private fun answer(lang: Language) = AnswerBuilder(lang, brusselsToday(clock), keys.activeKeys())

    private fun communeRefs(): Map<String, CommuneRef> =
        communes.findCommunes(null).associate { it.nisCode to CommuneRef(it.nisCode, it.nameFr, it.nameNl) }

    private fun view(
        row: CemeteryRow,
        answer: AnswerBuilder,
        communeRefs: Map<String, CommuneRef>,
    ): CemeteryView =
        CemeteryView(
            key = row.key,
            name = row.name,
            nameNl = row.nameNl,
            status = row.status,
            plotType = row.plotType,
            commune = row.commune,
            region = row.region,
            manager = row.manager,
            address = row.address,
            location = row.location,
            distanceM = row.distanceMeters?.toDecimetres(),
            conditions =
                ConditionsView(
                    // The import checks every resident commune against the commune table (rule `commune`).
                    residents = ResidentsView(row.residents, row.residentCommunes.mapNotNull { communeRefs[it] }),
                    concession = ConcessionView(row.concession, row.concessionBodies, row.concessionYears),
                    shroud = row.shroud,
                    orientation = row.orientation,
                ),
            places = places(row, answer),
            phones = phones(row.phones),
            email = row.email,
            website = row.website,
            note = row.note?.let { answer.text(modelMapper.readValue(it, LocalizedText::class.java)) },
            sources = sources(row.sources),
            verifiedAt = row.verifiedAt,
            stale = answer.stale(row.verifiedAt),
        )

    /** The places only with their source and date: the three are set together or not at all (V4). */
    private fun places(
        row: CemeteryRow,
        answer: AnswerBuilder,
    ): PlacesView? {
        val verifiedAt = row.placesVerifiedAt ?: return null
        return row.placesAvailable?.let { PlacesView(it, sources(row.placesSources), verifiedAt, answer.stale(verifiedAt)) }
    }
}
