package be.mazipro.janaza.content

import be.mazipro.janaza.content.rules.isStale
import be.mazipro.janaza.content.rules.needsReverification
import tools.jackson.databind.JsonNode
import java.security.MessageDigest
import java.time.DateTimeException
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

// The rules of section 4 of the M2-11 spec that read one file as a JSON tree, whatever its kind: `trimmed`, `date`,
// `translation-hash`, `personal-data`, `hours`, `cost-range`, and the warnings `reverify` and `stale`. They need no
// model, so they also run on a file that its schema refuses. None of their messages quotes the value found.

/** The earliest date a rule may have been verified or reviewed. */
private val EARLIEST_DATE: LocalDate = LocalDate.of(2000, 1, 1)

private val DATE_SHAPE = Regex("""\d{4}-\d{2}-\d{2}""")
private val TIME_SHAPE = Regex("""\d{2}:\d{2}""")
private val TRANSLATIONS = listOf("nl", "ar", "tr")

/** The translations that carry the fingerprint of their FR text (ADR 0008). */
private val HASHED_STATUSES = setOf("a_relire", "relu")

/** Values that are contacts or fingerprints by design: the free-text check of `personal-data` skips them. */
private val CONTACT_KEYS = setOf("number", "email", "website", "url", "confirmed_public", "fr_hash")

/** An e-mail address of the form firstname.lastname@, which may name a person (N7). */
private val PERSONAL_EMAIL = Regex("""^[a-z]+\.[a-z]+@""", RegexOption.IGNORE_CASE)

private const val BELGIAN_MOBILE_PREFIX = "+324"
private const val FR_HASH_LENGTH = 16

/** The 16 first hex digits of the SHA-256 of the UTF-8 bytes of [fr] (ADR 0008, amendment of 2026-10-29). */
fun frHash(fr: String): String =
    MessageDigest
        .getInstance("SHA-256")
        .digest(fr.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
        .take(FR_HASH_LENGTH)

/** The problems of the tree rules in [tree], the content of [file], on [today] in Brussels. */
fun treeProblems(
    file: String,
    tree: JsonNode,
    today: LocalDate,
): List<Problem> = TreeWalk(file, today).apply { visit(tree, "", null, null) }.problems

private class TreeWalk(
    private val file: String,
    private val today: LocalDate,
) {
    val problems = mutableListOf<Problem>()

    private fun add(
        pointer: String,
        message: String,
        rule: String,
        severity: Severity = Severity.ERROR,
    ) {
        problems += Problem(file, pointer, message, rule, severity)
    }

    fun visit(
        node: JsonNode,
        at: String,
        key: String?,
        parent: JsonNode?,
    ) {
        when {
            node.isString -> {
                checkString(node.asString(), at, key, parent)
            }

            node.isArray -> {
                node.values().forEachIndexed { index, item -> visit(item, at.child(index), key, node) }
            }

            node.isObject -> {
                checkObject(node, at, key)
                node.properties().forEach { (name, value) -> visit(value, at.child(name), name, node) }
            }
        }
    }

    private fun checkString(
        value: String,
        at: String,
        key: String?,
        parent: JsonNode?,
    ) {
        checkTrimmed(value, at, newlineAllowed = isTextValue(key, parent))
        if (key !in CONTACT_KEYS && containsPhoneOrEmail(value)) {
            add(at, "contains a phone number or an e-mail address: contacts go in contacts or calls", "personal-data")
        }
        if ((key == "verified_at" || key == "reviewed_at") && DATE_SHAPE.matches(value)) checkDate(value, at, key)
    }

    /** A text shown to families may span lines: the FR of a text, the text of a translation. Nothing else may. */
    private fun isTextValue(
        key: String?,
        parent: JsonNode?,
    ): Boolean = parent != null && ((key == "fr" && isLocalizedText(parent)) || (key == "text" && parent.has("status")))

    private fun checkTrimmed(
        value: String,
        at: String,
        newlineAllowed: Boolean,
    ) {
        if (value != value.trim()) add(at, "starts or ends with a space", "trimmed")
        if (value.any { it.isISOControl() && !(newlineAllowed && it == '\n') }) add(at, "contains a control character", "trimmed")
        if (hasUnpairedSurrogate(value)) add(at, "contains an unpaired surrogate", "trimmed")
    }

    private fun checkDate(
        value: String,
        at: String,
        key: String,
    ) {
        val date =
            try {
                LocalDate.parse(value)
            } catch (_: DateTimeException) {
                return add(at, "is not a real date", "date")
            }
        when {
            date > today -> add(at, "date in the future", "date")
            date < EARLIEST_DATE -> add(at, "date before 2000-01-01", "date")
            key == "verified_at" -> checkFreshness(date, at)
        }
    }

    private fun checkFreshness(
        date: LocalDate,
        at: String,
    ) {
        val days = ChronoUnit.DAYS.between(date, today)
        when {
            isStale(
                date,
                today,
            ) -> add(at, "verified $days days ago: shown to families with a warning, re-verify (N10)", "stale", Severity.WARNING)

            needsReverification(date, today) -> add(at, "verified $days days ago, re-verify (E2)", "reverify", Severity.WARNING)
        }
    }

    private fun checkObject(
        node: JsonNode,
        at: String,
        key: String?,
    ) {
        if (isLocalizedText(node)) checkTranslationHashes(node, at)
        if (key == "contacts") checkContacts(node, at)
        checkHours(node, at)
        val min = node["min_eur"]?.takeIf { it.isIntegralNumber }?.bigIntegerValue()
        val max = node["max_eur"]?.takeIf { it.isIntegralNumber }?.bigIntegerValue()
        if (min != null && max != null && min > max) add(at.child("max_eur"), "is below min_eur", "cost-range")
    }

    private fun checkTranslationHashes(
        text: JsonNode,
        at: String,
    ) {
        val expected = frHash(text["fr"].asString())
        TRANSLATIONS.forEach { language ->
            val translation = text[language]
            val status = translation?.get("status").stringOrNull()
            val hash = translation?.get("fr_hash").stringOrNull()
            if (status in HASHED_STATUSES && hash != null && hash != expected) {
                add(
                    at.child(language, "fr_hash"),
                    // Between quotes, as it must be written: unquoted, YAML reads 16 digits as a number (sprint 3, part C).
                    "FR text changed: update the translation, set status a_relire, fr_hash \"$expected\"",
                    "translation-hash",
                )
            }
        }
    }

    /** `personal-data` (b) and (c): a mobile number or a firstname.lastname@ address only when confirmed public. */
    private fun checkContacts(
        contacts: JsonNode,
        at: String,
    ) {
        val confirmed = contacts.path("confirmed_public").values().mapNotNull { it.stringOrNull() }
        val numbers = contacts.path("phones").values().map { it["number"].stringOrNull() }
        numbers.forEachIndexed { index, number ->
            if (number != null && number.startsWith(BELGIAN_MOBILE_PREFIX) && number !in confirmed) {
                add(
                    at.child("phones", index, "number"),
                    "a Belgian mobile number is accepted only when listed in confirmed_public",
                    "personal-data",
                )
            }
        }
        val email = contacts["email"].stringOrNull()
        if (email != null && PERSONAL_EMAIL.containsMatchIn(email) && email !in confirmed) {
            add(
                at.child("email"),
                "an address of the form firstname.lastname@ is accepted only when listed in confirmed_public",
                "personal-data",
            )
        }
        contacts.path("confirmed_public").values().forEachIndexed { index, entry ->
            val value = entry.stringOrNull()
            if (value == null || (value !in numbers && value != email)) {
                add(at.child("confirmed_public", index), "matches no phone number nor the e-mail address of the file", "personal-data")
            }
        }
    }

    private fun checkHours(
        node: JsonNode,
        at: String,
    ) {
        val opens = node["opens"].stringOrNull()?.takeIf { TIME_SHAPE.matches(it) }
        val closes = node["closes"].stringOrNull()?.takeIf { TIME_SHAPE.matches(it) }
        if (opens != null && closes != null && closes <= opens) {
            add(at.child("closes"), "must be after opens: a night opening is written as two openings", "hours")
        }
        val zone = node["time_zone"].stringOrNull()
        if (zone != null && runCatching { ZoneId.of(zone) }.isFailure) add(at.child("time_zone"), "is not a known IANA time zone", "hours")
    }
}

/** A text in the four languages: a FR string and translation objects, unlike an official name (fr and nl strings). */
fun isLocalizedText(node: JsonNode): Boolean =
    node.isObject && node["fr"]?.isString == true && TRANSLATIONS.any { node[it]?.isObject == true }

/** A high surrogate without its low one, or a low one alone: YAML escapes can write them. */
private fun hasUnpairedSurrogate(value: String): Boolean {
    var index = 0
    while (index < value.length) {
        val char = value[index]
        when {
            char.isHighSurrogate() && value.getOrNull(index + 1)?.isLowSurrogate() == true -> index++
            char.isSurrogate() -> return true
        }
        index++
    }
    return false
}
