package be.mazipro.janaza.api

import io.swagger.v3.oas.annotations.media.Schema
import java.time.format.DateTimeParseException
import java.util.Base64

/** Pagination block of a keyset-paginated list (CLAUDE.md: cursor pagination). */
data class CursorPagination(
    @Schema(description = "Cursor of the next page, to send back as `cursor`. Null on the last page.")
    val nextCursor: String?,
    val hasMore: Boolean,
)

/**
 * Opaque keyset cursors: the parts (sort kind, sort key, id) joined by '|' and encoded in base64url.
 * Clients send them back as they are; anything else is rejected as an invalid `cursor` parameter.
 */
object OpaqueCursor {
    private const val SEPARATOR = "|"
    private val ENCODER = Base64.getUrlEncoder().withoutPadding()

    /** Encodes [parts], whose string forms must not contain '|'. */
    fun encode(vararg parts: Any): String = ENCODER.encodeToString(parts.joinToString(SEPARATOR).toByteArray())

    /** The parts of [value], which must have exactly [count] of them. */
    fun decode(
        value: String,
        count: Int,
    ): List<String> {
        val parts =
            try {
                String(Base64.getUrlDecoder().decode(value)).split(SEPARATOR)
            } catch (_: IllegalArgumentException) {
                invalid()
            }
        if (parts.size != count) invalid()
        return parts
    }

    /** Runs [parse] on decoded parts, turning a malformed part into an invalid `cursor` parameter. */
    fun <T> parse(parse: () -> T): T =
        try {
            parse()
        } catch (_: IllegalArgumentException) {
            invalid()
        } catch (_: DateTimeParseException) {
            invalid()
        }

    fun invalid(): Nothing = throw InvalidParameterException("cursor", "unknown or corrupted cursor")
}
