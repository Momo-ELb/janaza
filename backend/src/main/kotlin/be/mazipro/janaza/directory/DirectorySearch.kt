package be.mazipro.janaza.directory

import be.mazipro.janaza.api.InvalidParameterException
import be.mazipro.janaza.api.OpaqueCursor
import be.mazipro.janaza.api.ParameterError
import be.mazipro.janaza.content.Language
import java.util.Base64

// What the two directory searches share (M2-13 spec, sections 1 and 5): lang, position and radius, page size and cursor,
// with the messages of StageKamp's CampSearchParams. The invalid parameters are reported together.

/** The circle of a search by position. */
data class GeoCircle(
    val lat: Double,
    val lon: Double,
    val radiusMeters: Double,
)

/** Opaque keyset cursor: the sort key and the id of the last entry of a page. */
sealed interface DirectoryCursor {
    /** The id of the entry: an organization's UUID, a cemetery's key. */
    val id: String

    /**
     * A page sorted by the distance to ([originLat], [originLon]): the cursor carries its origin, so that it is refused
     * with another one, whose distances would skip or repeat entries (review of sprint 2).
     */
    data class ByDistance(
        val distanceMeters: Double,
        val originLat: Double,
        val originLon: Double,
        override val id: String,
    ) : DirectoryCursor

    data class ByName(
        val name: String,
        override val id: String,
    ) : DirectoryCursor

    fun encode(): String =
        when (this) {
            // Double.toString gives back the same double: the origin compares exactly with the next request's.
            is ByDistance -> OpaqueCursor.encode(DISTANCE, "$distanceMeters$ORIGIN_SEPARATOR$originLat$ORIGIN_SEPARATOR$originLon", id)

            // A name may hold the separator of the cursor's parts: it is encoded on its own.
            is ByName -> OpaqueCursor.encode(NAME, NAME_ENCODER.encodeToString(name.toByteArray()), id)
        }

    companion object {
        private const val DISTANCE = "d"
        private const val NAME = "n"
        private const val PARTS = 3
        private const val ORIGIN_SEPARATOR = '@'
        private const val DISTANCE_PARTS = 3
        private val NAME_ENCODER = Base64.getUrlEncoder().withoutPadding()

        /** The cursor of [value], whose id must pass [validId]; an invalid `cursor` parameter otherwise. */
        fun decode(
            value: String,
            validId: (String) -> Boolean,
        ): DirectoryCursor {
            val (kind, key, id) = OpaqueCursor.decode(value, PARTS)
            return OpaqueCursor.parse {
                if (!validId(id)) OpaqueCursor.invalid()
                when (kind) {
                    DISTANCE -> byDistance(key, id)
                    NAME -> ByName(String(Base64.getUrlDecoder().decode(key)), id)
                    else -> OpaqueCursor.invalid()
                }
            }
        }

        /** `<distance>@<lat>@<lon>`: a finite distance, not negative, from a finite origin. */
        private fun byDistance(
            key: String,
            id: String,
        ): ByDistance {
            val parts = key.split(ORIGIN_SEPARATOR)
            if (parts.size != DISTANCE_PARTS) OpaqueCursor.invalid()
            val (distance, lat, lon) = parts.map { it.toDouble() }
            val valid = distance >= 0 && listOf(distance, lat, lon).all { it.isFinite() }
            return if (valid) ByDistance(distance, lat, lon, id) else OpaqueCursor.invalid()
        }
    }
}

/** The invalid parameters of a search, collected to be reported together. */
class SearchChecks {
    private val errors = mutableListOf<ParameterError>()

    fun invalid(
        parameter: String,
        message: String,
    ) {
        errors += ParameterError(parameter, message)
    }

    /** Throws the invalid parameters found, if any. */
    fun throwIfAny() {
        if (errors.isNotEmpty()) throw InvalidParameterException(errors.toList())
    }

    /** `lang`, required: FR, NL, AR or TR. */
    fun lang(value: String?): Language? {
        if (value == null) invalid("lang", "is required")
        return value?.let { enumValue("lang", it, Language.entries) }
    }

    /** One of [entries] by name, or null when absent or invalid. */
    fun <E : Enum<E>> enumValue(
        parameter: String,
        value: String?,
        entries: List<E>,
    ): E? {
        val found = value?.let { entries.firstOrNull { entry -> entry.name == it } }
        if (value != null && found == null) invalid(parameter, "must be one of ${entries.joinToString()}")
        return found
    }

    /** A repeatable parameter: each value one of [entries]; the values combine with OR. */
    fun <E : Enum<E>> enumValues(
        parameter: String,
        values: List<String>?,
        entries: List<E>,
    ): List<E> {
        val found = values.orEmpty().map { value -> entries.firstOrNull { it.name == value } }
        if (null in found) invalid(parameter, "must be one of ${entries.joinToString()}")
        return found.filterNotNull().distinct()
    }

    /** A 5-digit REFNIS code. A well-formed but unknown commune matches nothing, as in StageKamp. */
    fun nisCode(
        parameter: String,
        value: String?,
    ): String? {
        val valid = value?.takeIf { NIS_CODE.matches(it) }
        if (value != null && valid == null) invalid(parameter, "must be a 5-digit NIS code")
        return valid
    }

    /**
     * A filter that only makes sense as true: false is refused rather than read as "no filter", and so is any other
     * spelling ("yes", "1", "on"), which Spring would otherwise read as true.
     */
    fun trueWhenPresent(
        parameter: String,
        value: String?,
    ): Boolean {
        if (value != null && value != "true") invalid(parameter, "must be true when present")
        return value == "true"
    }

    /** lat and lon go together; radiusKm (10 by default) needs them. Null without a position or when it is invalid. */
    fun origin(
        lat: Double?,
        lon: Double?,
        radiusKm: Double?,
    ): GeoCircle? =
        when {
            lat == null && lon == null -> {
                if (radiusKm != null) invalid("radiusKm", "requires lat and lon")
                null
            }

            lat == null || lon == null -> {
                invalid(if (lat == null) "lat" else "lon", "lat and lon go together")
                null
            }

            else -> {
                circle(lat, lon, radiusKm ?: DEFAULT_RADIUS_KM)
            }
        }

    private fun circle(
        lat: Double,
        lon: Double,
        radiusKm: Double,
    ): GeoCircle? {
        val before = errors.size
        // NaN fails every comparison: it is refused like any value out of bounds.
        if (lat !in -MAX_LATITUDE..MAX_LATITUDE) invalid("lat", "must be between -90 and 90")
        if (lon !in -MAX_LONGITUDE..MAX_LONGITUDE) invalid("lon", "must be between -180 and 180")
        if (!radiusKm.isFinite() || radiusKm <= 0 || radiusKm > MAX_RADIUS_KM) invalid("radiusKm", "must be greater than 0 and at most 50")
        return if (errors.size > before) null else GeoCircle(lat, lon, radiusKm * METERS_PER_KM)
    }

    fun limit(value: Int): Int {
        if (value !in 1..MAX_LIMIT) invalid("limit", "must be between 1 and $MAX_LIMIT")
        return value
    }

    /**
     * The cursor of the previous page, which must come from the same kind of search: by name without [lat] and [lon], by
     * distance from the same origin with them.
     */
    fun cursor(
        value: String?,
        lat: Double?,
        lon: Double?,
        validId: (String) -> Boolean,
    ): DirectoryCursor? {
        val cursor =
            value?.let {
                try {
                    DirectoryCursor.decode(it, validId)
                } catch (e: InvalidParameterException) {
                    invalid(e.parameter, e.errors.first().message)
                    null
                }
            }
        val matches =
            when (cursor) {
                null -> true
                is DirectoryCursor.ByName -> lat == null || lon == null
                is DirectoryCursor.ByDistance -> cursor.originLat == lat && cursor.originLon == lon
            }
        if (!matches) invalid("cursor", "does not match the current search")
        return cursor
    }

    companion object {
        /** 50 by default: the app synchronizes the whole directory for offline use (N4) in a few pages. */
        const val DEFAULT_LIMIT = 50
        const val MAX_LIMIT = 100
        const val DEFAULT_RADIUS_KM = 10.0
        const val MAX_RADIUS_KM = 50.0
        private const val MAX_LATITUDE = 90.0
        private const val MAX_LONGITUDE = 180.0
        private const val METERS_PER_KM = 1000
        private val NIS_CODE = Regex("^[0-9]{5}$")
    }
}
