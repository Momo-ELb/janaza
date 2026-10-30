package be.mazipro.janaza.content

import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.api.lowlevel.Parse
import org.snakeyaml.engine.v2.events.AliasEvent
import org.snakeyaml.engine.v2.events.CollectionStartEvent
import org.snakeyaml.engine.v2.events.DocumentStartEvent
import org.snakeyaml.engine.v2.events.Event
import org.snakeyaml.engine.v2.events.NodeEvent
import org.snakeyaml.engine.v2.events.ScalarEvent
import org.snakeyaml.engine.v2.exceptions.DuplicateKeyException
import org.snakeyaml.engine.v2.exceptions.Mark
import org.snakeyaml.engine.v2.exceptions.MarkedYamlEngineException
import org.snakeyaml.engine.v2.exceptions.YamlEngineException
import org.snakeyaml.engine.v2.schema.CoreSchema
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.JsonNodeFactory
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

// Rule `yaml` (M2-11 spec, sections 2 and 4): UTF-8, one document, YAML 1.2 core schema (`09:00` and `NO` stay strings),
// no duplicate key, and none of the features that hide a change in a diff or that web-public and yq would read
// differently: anchors, aliases, tags and merge keys. Messages give a line and a column, never the text found.

/** A content file read as a JSON tree, or why it could not be. */
sealed interface YamlResult {
    data class Read(
        val tree: JsonNode,
    ) : YamlResult

    data class Refused(
        val problems: List<String>,
    ) : YamlResult
}

/** The rule id of [readYaml]'s problems. */
const val YAML_RULE = "yaml"

private fun settings(): LoadSettings =
    LoadSettings
        .builder()
        .setSchema(CoreSchema())
        .setAllowDuplicateKeys(false)
        .setAllowRecursiveKeys(false)
        .setAllowNonScalarKeys(false)
        .build()

/** Reads [bytes] as one YAML 1.2 document, converted to a JSON tree; the problems are messages of the rule `yaml`. */
fun readYaml(bytes: ByteArray): YamlResult {
    val text = utf8(bytes) ?: return YamlResult.Refused(listOf("not valid UTF-8"))
    val refused = eventProblems(text)
    return if (refused.isEmpty()) load(text) else YamlResult.Refused(refused)
}

/** [bytes] as UTF-8, or null when they are not: a Latin-1 file would otherwise be read with replacement characters. */
private fun utf8(bytes: ByteArray): String? =
    try {
        StandardCharsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

private fun load(text: String): YamlResult =
    try {
        YamlResult.Read(toJson(Load(settings()).loadFromString(text)))
    } catch (e: DuplicateKeyException) {
        YamlResult.Refused(listOf("duplicate key${at(e.problemMark.orElse(null))}"))
    } catch (e: YamlEngineException) {
        YamlResult.Refused(listOf(notYaml(e)))
    }

private fun notYaml(e: YamlEngineException): String = "not valid YAML${at((e as? MarkedYamlEngineException)?.problemMark?.orElse(null))}"

private fun at(mark: Mark?): String = mark?.let { " at line ${it.line + 1}, column ${it.column + 1}" }.orEmpty()

private fun at(event: Event): String = at(event.startMark.orElse(null))

/** The features that a content file may not use, found in its parsing events, or why it cannot be parsed. */
private fun eventProblems(text: String): List<String> =
    try {
        featureProblems(Parse(settings()).parseString(text))
    } catch (e: YamlEngineException) {
        listOf(notYaml(e))
    }

private fun featureProblems(events: Iterable<Event>): List<String> =
    buildList {
        var documents = 0
        events.forEach { event ->
            when {
                event is DocumentStartEvent -> if (++documents == 2) add("more than one document${at(event)}")
                event is AliasEvent -> add("alias${at(event)}: aliases are not allowed")
                event is NodeEvent && event.anchor.isPresent -> add("anchor${at(event)}: anchors are not allowed")
            }
            val tag = (event as? ScalarEvent)?.tag ?: (event as? CollectionStartEvent)?.tag
            if (tag?.isPresent == true) add("tag${at(event)}: tags are not allowed")
            if (event is ScalarEvent && event.isPlain && event.value == "<<") add("merge key${at(event)}: merge keys are not allowed")
        }
    }

private val nodes = JsonNodeFactory.instance

/** The JSON tree of a value loaded with the core schema: maps, lists, strings, numbers, booleans and null. */
private fun toJson(value: Any?): JsonNode =
    when (value) {
        null -> nodes.nullNode()

        is Map<*, *> -> nodes.objectNode().also { node -> value.forEach { (key, item) -> node.set(key.toString(), toJson(item)) } }

        is List<*> -> nodes.arrayNode().also { node -> value.forEach { node.add(toJson(it)) } }

        is String -> nodes.stringNode(value)

        is Boolean -> nodes.booleanNode(value)

        is Number -> number(value)

        // The core schema builds nothing else; a tag would, and tags are refused before loading.
        else -> nodes.stringNode(value.toString())
    }

/** The integers of the core schema are Integer, Long or BigInteger as their size needs, its floats Double. */
private fun number(value: Number): JsonNode =
    when (value) {
        is Int -> nodes.numberNode(value)
        is Long -> nodes.numberNode(value)
        is BigInteger -> nodes.numberNode(value)
        else -> nodes.numberNode(value.toDouble())
    }
