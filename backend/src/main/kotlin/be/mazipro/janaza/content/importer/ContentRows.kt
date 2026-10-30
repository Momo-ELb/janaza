package be.mazipro.janaza.content.importer

import be.mazipro.janaza.content.Authority
import be.mazipro.janaza.content.Cemetery
import be.mazipro.janaza.content.Checklist
import be.mazipro.janaza.content.Consulate
import be.mazipro.janaza.content.Contacts
import be.mazipro.janaza.content.Location
import be.mazipro.janaza.content.OfficialName
import be.mazipro.janaza.content.Region
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate

// The rows the import writes for a valid file (M2-09 and M2-10 spec, section 6; M2-12 spec, section 3): the model gives
// the columns, the YAML tree the JSON stored as written (phones, sources, localized texts, the whole checklist).

private val json: JsonMapper = JsonMapper.builder().build()

/** The localized texts of an authority or a consulate, stored in organization.details as in the YAML. */
private val DETAILS = listOf("note", "jurisdiction", "documents")

/** [value] as JSON text, to bind and cast to jsonb. */
internal fun jsonText(value: Any): String = json.writeValueAsString(value)

/** The checklist table: the whole validated file, as written. */
internal fun checklistRow(
    checklist: Checklist,
    tree: JsonNode,
    file: ActiveFile,
    revision: Int,
): Map<String, Any?> =
    mapOf(
        "region" to checklist.region.name,
        "destination" to checklist.destination.name,
        "status" to checklist.status.name,
        "revision" to revision,
        "content" to jsonText(tree),
        "sha256" to file.sha256,
    )

/** The cemetery table, keyed by the file name. */
internal fun cemeteryRow(
    cemetery: Cemetery,
    tree: JsonNode,
    file: ActiveFile,
    revision: Int,
): Map<String, Any?> {
    val conditions = cemetery.conditions
    return mapOf(
        "key" to file.contentKey,
        "revision" to revision,
        "name" to cemetery.name.fr,
        "nameNl" to cemetery.name.nl,
        "commune" to cemetery.commune,
        "manager" to cemetery.manager,
        "status" to cemetery.status.name,
        "plotType" to cemetery.plotType.name,
        "address" to cemetery.address,
        "lat" to cemetery.location?.lat,
        "lon" to cemetery.location?.lon,
        "residents" to conditions.residents.rule.name,
        "residentCommunes" to jsonText(conditions.residents.communes.orEmpty()),
        "concession" to conditions.concession.rule.name,
        "concessionBodies" to conditions.concession.bodies,
        "concessionYears" to jsonText(conditions.concession.durationsYears.orEmpty()),
        "shroud" to conditions.shroud.name,
        "orientation" to conditions.orientation.name,
        "placesAvailable" to cemetery.places?.count,
        "placesSources" to tree.path("places").get("sources")?.let { jsonText(it) },
        "placesVerifiedAt" to cemetery.places?.verifiedAt,
        "phones" to phonesJson(tree),
        "email" to cemetery.contacts?.email,
        "website" to cemetery.contacts?.website,
        "note" to tree.get("note")?.let { jsonText(it) },
        "sources" to jsonText(tree.get("sources")),
        "verifiedAt" to cemetery.verifiedAt,
    )
}

/** The organization table for an authority: a commune or an intercommunale. */
internal fun authorityRow(
    authority: Authority,
    tree: JsonNode,
    file: ActiveFile,
    revision: Int,
): Map<String, Any?> =
    with(authority) {
        ImportedOrganization(type.name, name, region, commune, address, location, contacts, null, verifiedAt)
    }.row(tree, file, revision)

/** The organization table for a consulate, with its country (B4). */
internal fun consulateRow(
    consulate: Consulate,
    tree: JsonNode,
    file: ActiveFile,
    revision: Int,
): Map<String, Any?> =
    with(consulate) {
        ImportedOrganization("CONSULATE", name, region, commune, address, location, contacts, country, verifiedAt)
    }.row(tree, file, revision)

/** The columns that an authority and a consulate both fill. */
private class ImportedOrganization(
    val type: String,
    val name: OfficialName,
    val region: Region,
    val commune: String?,
    val address: String,
    val location: Location,
    val contacts: Contacts,
    val country: String?,
    val verifiedAt: LocalDate,
) {
    fun row(
        tree: JsonNode,
        file: ActiveFile,
        revision: Int,
    ): Map<String, Any?> =
        mapOf(
            "type" to type,
            "key" to file.contentKey,
            "revision" to revision,
            "name" to name.fr,
            "nameNl" to name.nl,
            "address" to address,
            "commune" to commune,
            "region" to region.name,
            "lat" to location.lat,
            "lon" to location.lon,
            "phones" to phonesJson(tree),
            "email" to contacts.email,
            "website" to contacts.website,
            // B3, A5: reachable 24/7 when at least one number is always open.
            "onCall" to contacts.phones.any { it.alwaysOpen == true },
            "country" to country,
            "details" to detailsJson(tree),
            "sources" to jsonText(tree.get("sources")),
            "verifiedAt" to verifiedAt,
        )
}

/** The phones as written in the file ([{number, label, always_open?, hours?, time_zone?}]), `[]` without contacts. */
private fun phonesJson(tree: JsonNode): String = jsonText(tree.path("contacts").get("phones") ?: json.createArrayNode())

/** `{note?, jurisdiction?, documents?}` as written in the file. */
private fun detailsJson(tree: JsonNode): String {
    val details = json.createObjectNode()
    DETAILS.forEach { key -> tree.get(key)?.let { details.set(key, it) } }
    return jsonText(details)
}
