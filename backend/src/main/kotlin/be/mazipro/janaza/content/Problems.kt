package be.mazipro.janaza.content

/** An error fails the validation; a warning (`reverify`, `stale`) never does. */
enum class Severity { ERROR, WARNING }

/**
 * A problem found in a content file: its path relative to content/, the JSON pointer of the value ("" for the whole
 * file), a message in English and the id of the rule (M2-11 spec, sections 3 to 5). The message never quotes the value
 * found: a text may hold the phone number that the rule `personal-data` has just detected.
 */
data class Problem(
    val file: String,
    val pointer: String,
    val message: String,
    val rule: String,
    val severity: Severity = Severity.ERROR,
) {
    /** The line validateContent prints: `content/<file>: <pointer>: <message> [<rule>]`, prefixed for a warning. */
    fun line(): String {
        val location = if (pointer.isEmpty()) "content/$file" else "content/$file: $pointer"
        val text = "$location: $message [$rule]"
        return if (severity == Severity.WARNING) "warning: $text" else text
    }

    companion object {
        /** By file, then by pointer with array indexes in numeric order (`/steps/2` before `/steps/10`), then by rule. */
        val ORDER: Comparator<Problem> =
            compareBy<Problem> { it.file }
                .thenComparator { a, b -> comparePointers(a.pointer, b.pointer) }
                .thenBy { it.rule }
                .thenBy { it.message }

        private fun comparePointers(
            a: String,
            b: String,
        ): Int {
            val left = a.split('/')
            val right = b.split('/')
            left.zip(right).forEach { (x, y) ->
                val order =
                    when {
                        x.isIndex() && y.isIndex() -> x.toInt().compareTo(y.toInt())
                        else -> x.compareTo(y)
                    }
                if (order != 0) return order
            }
            return left.size.compareTo(right.size)
        }

        private fun String.isIndex(): Boolean = isNotEmpty() && length < MAX_INDEX_DIGITS && all { it.isDigit() }

        private const val MAX_INDEX_DIGITS = 9
    }
}

/** A JSON pointer (RFC 6901) to [segments], from the root: `pointer("steps", 3, "verified_at")` is `/steps/3/verified_at`. */
fun pointer(vararg segments: Any): String = segments.joinToString("") { "/" + it.toString().replace("~", "~0").replace("/", "~1") }

/** [this] pointer followed by [segments]. */
fun String.child(vararg segments: Any): String = this + pointer(*segments)

/** The text of a string node, or null for any other node (missing, null, number, object...). */
fun tools.jackson.databind.JsonNode?.stringOrNull(): String? = this?.takeIf { it.isString }?.asString()
