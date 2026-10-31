package be.mazipro.janaza.content.export

// The HTML of the review pages (sprint 3 spec, part D.3): element and attribute names are literals of the page code,
// and every text and attribute value goes through escapeHtml. A content string can never become markup.

/** [text] escaped for an HTML text or a quoted attribute value. */
fun escapeHtml(text: String): String =
    buildString(text.length) {
        text.forEach { char ->
            when (char) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(char)
            }
        }
    }

/** A page written element by element. */
class Html {
    private val out = StringBuilder()

    /** `<name attributes>content</name>`, the attribute values escaped. */
    fun element(
        name: String,
        vararg attributes: Pair<String, String>,
        content: Html.() -> Unit = {},
    ) {
        open(name, attributes)
        content()
        out.append("</").append(name).append('>')
    }

    /** An element without content or end tag (`<meta …>`). */
    fun void(
        name: String,
        vararg attributes: Pair<String, String>,
    ) {
        open(name, attributes)
    }

    /** `<name attributes>text</name>`, the text escaped. */
    fun element(
        name: String,
        text: String,
        vararg attributes: Pair<String, String>,
    ) = element(name, *attributes) { text(text) }

    /** A text, escaped. */
    fun text(value: String) {
        out.append(escapeHtml(value))
    }

    /** Markup written by the page code itself (the doctype, the style sheet): never a content string. */
    fun markup(literal: String) {
        out.append(literal)
    }

    private fun open(
        name: String,
        attributes: Array<out Pair<String, String>>,
    ) {
        out.append('<').append(name)
        attributes.forEach { (key, value) ->
            out
                .append(' ')
                .append(key)
                .append("=\"")
                .append(escapeHtml(value))
                .append('"')
        }
        out.append('>')
    }

    override fun toString(): String = out.toString()
}
