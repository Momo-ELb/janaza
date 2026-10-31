package be.mazipro.janaza.directory

import be.mazipro.janaza.api.CursorPagination
import be.mazipro.janaza.content.CemeteryStatus
import be.mazipro.janaza.content.ConcessionRule
import be.mazipro.janaza.content.Location
import be.mazipro.janaza.content.Opening
import be.mazipro.janaza.content.Orientation
import be.mazipro.janaza.content.PhoneLabel
import be.mazipro.janaza.content.PlotType
import be.mazipro.janaza.content.Region
import be.mazipro.janaza.content.ResidentsRule
import be.mazipro.janaza.content.Shroud
import be.mazipro.janaza.content.Source
import be.mazipro.janaza.content.view.STALE_DESCRIPTION
import be.mazipro.janaza.content.view.SourcedDocumentsView
import be.mazipro.janaza.content.view.SourcedTextView
import be.mazipro.janaza.content.view.Text
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.util.UUID

// The directory as the API serves it (M2-13 spec, sections 2 and 3): the same element in a list and in a detail.
// Official names, addresses, numbers and source labels are not translated (ADR 0008, amendment of 2026-10-29).

/** The types of the directory's organizations (organization.type, V3). */
enum class OrganizationType { MOSQUE, FUNERAL_HOME, COMMUNE, INTERCOMMUNALE, CONSULATE }

/** What a funeral home offers (B3). */
enum class FuneralService { WASHING, TRANSPORT, REPATRIATION }

data class CommuneRef(
    @Schema(description = "Official REFNIS code (Statbel)", example = "21001")
    val nisCode: String,
    val nameFr: String,
    val nameNl: String?,
)

data class PhoneView(
    @Schema(description = "Number in international format, always shown left to right", example = "+3220000002")
    val number: String,
    val label: PhoneLabel,
    @Schema(description = "Reachable 24/7")
    val alwaysOpen: Boolean,
    @Schema(description = "Opening hours; null when unknown (always null for a number reachable 24/7)")
    val hours: List<Opening>?,
    @Schema(description = "Time zone of the hours, Europe/Brussels unless the number is abroad", example = "Europe/Brussels")
    val timeZone: String,
)

/** An organization of the directory: mosque, funeral home, commune, intercommunale or consulate (B2 to B4, A5). */
data class OrganizationView(
    val id: UUID,
    @Schema(description = "Content key of an entry imported from content/ (calls of the checklists); null for a mosque or a funeral home")
    val key: String?,
    val type: OrganizationType,
    @Schema(description = "Official name, not translated")
    val name: String,
    @Schema(description = "Official Dutch name, when there is one")
    val nameNl: String?,
    val address: String,
    @Schema(description = "Commune of the address; null outside the commune table")
    val commune: CommuneRef?,
    val region: Region,
    val location: Location,
    @Schema(description = "Distance in metres from lat/lon; null without a position")
    val distanceM: Double?,
    @Schema(description = "ISO 639 codes: preaching languages of a mosque (B2), languages spoken elsewhere")
    val languages: List<String>,
    val phones: List<PhoneView>,
    val email: String?,
    val website: String?,
    @Schema(description = "At least one number is reachable 24/7 (A5, B3)")
    val onCall: Boolean,
    @Schema(description = "Mosques only: a washing room; null when unknown or for another type")
    val washingRoom: Boolean?,
    @Schema(description = "Funeral homes only")
    val services: List<FuneralService>,
    @Schema(description = "Funeral homes only: ISO 3166-1 alpha-2 countries of repatriation")
    val repatriationCountries: List<String>,
    @Schema(description = "Funeral homes only: regions served (B3)")
    val serviceRegions: List<Region>,
    @Schema(description = "Consulates only: the country represented, ISO 3166-1 alpha-2")
    val country: String?,
    @Schema(description = "Consulates only: which deaths the consulate handles (B4)")
    val jurisdiction: SourcedTextView?,
    @Schema(description = "Consulates only: the documents of a repatriation (B4)")
    val documents: SourcedDocumentsView?,
    val note: Text?,
    @Schema(description = "Sources of an entry imported from content/; empty for an entry verified by the team")
    val sources: List<Source>,
    val verifiedAt: LocalDate,
    @Schema(description = STALE_DESCRIPTION)
    val stale: Boolean,
)

/**
 * The manager of a cemetery: a commune or an intercommunale of the directory, with its own commune and region, which may
 * differ from the cemetery's ("managed by the commune of Forest" for a cemetery in Beersel, sprint 3 spec, part A).
 */
data class ManagerView(
    val id: UUID,
    val key: String,
    val type: OrganizationType,
    val name: String,
    val nameNl: String?,
    @Schema(
        description = "Commune of the manager (an intercommunale: the commune of its seat); null when unknown or outside the commune table",
    )
    val commune: CommuneRef?,
    @Schema(description = "Region of the manager, which may differ from the cemetery's")
    val region: Region,
)

data class ResidentsView(
    @Schema(description = "RESIDENTS_ONLY: only the residents of the listed communes for sure; UNKNOWN: ask the manager")
    val rule: ResidentsRule,
    @Schema(description = "Communes whose residents are accepted for sure")
    val communes: List<CommuneRef>,
)

data class ConcessionView(
    val rule: ConcessionRule,
    @Schema(description = "Bodies of the concession offered (a concession for 3 bodies), not a number of concessions")
    val bodies: Int?,
    val durationsYears: List<Int>,
)

/** The conditions of a cemetery: UNKNOWN means "to ask the manager", never "no" (N10). */
data class ConditionsView(
    val residents: ResidentsView,
    val concession: ConcessionView,
    @Schema(description = "What the manager does about a burial in a shroud")
    val shroud: Shroud,
    @Schema(description = "What the manager declares about the orientation of the graves, without opinion (N12)")
    val orientation: Orientation,
)

/** Available places, only when a source publishes them, with their own source and freshness (ADR 0003). */
data class PlacesView(
    val available: Int,
    val sources: List<Source>,
    val verifiedAt: LocalDate,
    @Schema(description = STALE_DESCRIPTION)
    val stale: Boolean,
)

/** A cemetery with a Muslim or multi-faith plot (B1). */
data class CemeteryView(
    val key: String,
    val name: String,
    val nameNl: String?,
    val status: CemeteryStatus,
    val plotType: PlotType,
    @Schema(
        description = "Commune of the place, which may be outside the Brussels-Capital Region (a Brussels commune's cemetery in Flanders)",
    )
    val commune: CommuneRef,
    @Schema(description = "Region of the place: its rules apply to the cemetery")
    val region: Region,
    val manager: ManagerView,
    val address: String?,
    @Schema(description = "Null for a planned plot whose place is not published")
    val location: Location?,
    @Schema(description = "Distance in metres from lat/lon; null without a position")
    val distanceM: Double?,
    val conditions: ConditionsView,
    @Schema(description = "Null when no source publishes the available places")
    val places: PlacesView?,
    val phones: List<PhoneView>,
    val email: String?,
    val website: String?,
    val note: Text?,
    val sources: List<Source>,
    val verifiedAt: LocalDate,
    @Schema(description = STALE_DESCRIPTION)
    val stale: Boolean,
)

/** Response of GET /api/v1/organizations. */
data class OrganizationPage(
    val data: List<OrganizationView>,
    val pagination: CursorPagination,
)

/** Response of GET /api/v1/cemeteries. */
data class CemeteryPage(
    val data: List<CemeteryView>,
    val pagination: CursorPagination,
)
