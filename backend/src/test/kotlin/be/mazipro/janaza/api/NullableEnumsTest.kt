package be.mazipro.janaza.api

import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.media.ArraySchema
import io.swagger.v3.oas.models.media.ObjectSchema
import io.swagger.v3.oas.models.media.Schema
import io.swagger.v3.oas.models.media.StringSchema
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Under OpenAPI 3.1, a nullable enum lists null among its values (D2 of StageKamp's M1-10 e2e run). */
class NullableEnumsTest {
    private fun enumOf(
        vararg values: String,
        nullable: Boolean = true,
    ): Schema<*> =
        StringSchema().apply {
            types = if (nullable) setOf("string", "null") else setOf("string")
            values.forEach { addEnumItem(it) }
        }

    @Test
    fun `adds null to the enum of a nullable property, item or oneOf member, once, and nowhere else`() {
        val property = enumOf("SENT", "FAILED")
        val openApi30Style = StringSchema().apply { nullable = true }.also { it.addEnumItem("FR") }
        val notNullable = enumOf("QUEUED", nullable = false)
        val item = enumOf("A")
        val member = enumOf("B")
        val withoutEnum = StringSchema().apply { types = setOf("string", "null") }
        val alreadyNull = enumOf("C").also { allowNullInNullableEnums(document(ObjectSchema().addProperty("p", it))) }
        val openApi =
            document(
                ObjectSchema()
                    .addProperty("deliveryStatus", property)
                    .addProperty("language", openApi30Style)
                    .addProperty("status", notNullable)
                    .addProperty("list", ArraySchema().items(item))
                    .addProperty("either", Schema<Any>().oneOf(listOf(member, Schema<Any>().apply { types = setOf("null") })))
                    .addProperty("text", withoutEnum)
                    .addProperty("again", alreadyNull),
            )

        allowNullInNullableEnums(openApi)
        allowNullInNullableEnums(openApi)

        assertEquals(listOf("SENT", "FAILED", null), property.enum)
        assertEquals(listOf("FR", null), openApi30Style.enum)
        assertEquals(listOf("QUEUED"), notNullable.enum, "a property that refuses null keeps an enum without it")
        assertEquals(listOf("A", null), item.enum)
        assertEquals(listOf("B", null), member.enum)
        assertNull(withoutEnum.enum)
        assertEquals(listOf("C", null), alreadyNull.enum, "null once")
    }

    private fun document(schema: Schema<*>): OpenAPI = OpenAPI().components(Components().addSchemas("Thing", schema))
}
