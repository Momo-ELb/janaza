package be.mazipro.janaza.api

import be.mazipro.janaza.security.InternalToken
import io.swagger.v3.core.converter.AnnotatedType
import io.swagger.v3.core.converter.ModelConverter
import io.swagger.v3.core.converter.ModelConverterContext
import io.swagger.v3.core.converter.ModelConverters
import io.swagger.v3.core.util.Json
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.media.ObjectSchema
import io.swagger.v3.oas.models.security.SecurityScheme
import org.springdoc.core.customizers.OpenApiCustomizer
import org.springdoc.core.properties.SpringDocConfigProperties
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.node.ObjectNode
import io.swagger.v3.oas.models.media.Schema as SchemaModel

/**
 * OpenAPI 3.1 document generated from the code by springdoc, on /v3/api-docs.
 * Swagger UI (/swagger-ui.html) is off by default: SPRINGDOC_SWAGGER_UI_ENABLED=true turns it on (local stack).
 */
@Configuration(proxyBeanMethods = false)
class OpenApiConfiguration {
    @Bean
    fun janazaOpenApi(): OpenAPI =
        OpenAPI()
            .info(
                Info()
                    .title("Janaza API")
                    .version("v1")
                    .description(
                        "Guidance for Muslim families in Belgium after a death, burial places and funeral prayer (janaza) " +
                            "announcements published by verified mosques and funeral homes. " +
                            "JSON in camelCase, dates in ISO format, instants in ISO-8601 UTC, date rules in Europe/Brussels time. " +
                            "Lists are paginated with an opaque cursor, except short reference lists. " +
                            "Errors are RFC 9457 problem details (application/problem+json). " +
                            "Read operations are public. Every other operation needs the Firebase ID token of the " +
                            "signed-in user (bearerAuth): the account (/api/v1/me), the publisher portal (/api/v1/publisher, " +
                            "an active publisher) and the team's back office (/api/v1/admin, an admin). The roles are read in " +
                            "the database on every request, never from the token. The internal operations (/api/v1/internal) " +
                            "are read by the public pages only, with the internal token (internalToken).",
                    ),
            ).components(
                Components()
                    .addSecuritySchemes(
                        BEARER_AUTH,
                        SecurityScheme()
                            .type(SecurityScheme.Type.HTTP)
                            .scheme("bearer")
                            .bearerFormat("JWT")
                            .description(
                                "Firebase ID token of the signed-in user, in an Authorization: Bearer header. " +
                                    "Read on the operations that need it only: the public operations ignore the header.",
                            ),
                    ).addSecuritySchemes(
                        INTERNAL_TOKEN_AUTH,
                        SecurityScheme()
                            .type(SecurityScheme.Type.APIKEY)
                            .`in`(SecurityScheme.In.HEADER)
                            .name(InternalToken.HEADER)
                            .description(
                                "The internal token of the public pages (Astro), on the internal network only (ADR 0005, " +
                                    "point 2): /api/v1/internal answers 404 without it.",
                            ),
                    ),
            )

    /**
     * The PATCH bodies are read as a JSON tree (ObjectNode) and documented with their own schema (@RequestBody of swagger).
     * The tree itself resolves to a plain object, before springdoc's polymorphic converter introspects it: a Jackson 3
     * class whose two setAll methods Jackson 2, which springdoc uses, reads as conflicting setters ("Conflicting setter
     * definitions for property all", a WARN at each generation of the document). SpringDocUtils.replaceWithSchema acts
     * after that converter, too late; so does a ModelConverter bean, which springdoc puts behind its own. Added once every
     * singleton exists, so after springdoc's converters, at the head of the chain.
     */
    @Bean
    fun jsonTreeAsObject(properties: SpringDocConfigProperties): SmartInitializingSingleton =
        SmartInitializingSingleton {
            ModelConverters.getInstance(properties.isOpenapi31).apply {
                // Once per JVM, whatever the number of application contexts (the tests start several).
                removeConverter(JsonTreeAsObject)
                addConverter(JsonTreeAsObject)
            }
        }

    /** Required properties from the Kotlin constructors (see [KotlinRequiredPropertiesConverter]). */
    @Bean
    fun kotlinRequiredProperties(): KotlinRequiredPropertiesConverter = KotlinRequiredPropertiesConverter()

    /**
     * Runs on the finished document, after springdoc's Kotlin support has marked every `Type?` nullable: the properties
     * that refuse null lose their nullability, then the enums still nullable accept null (D2 of StageKamp's M1-10 e2e run).
     */
    @Bean
    fun neverNullProperties(converter: KotlinRequiredPropertiesConverter): OpenApiCustomizer =
        OpenApiCustomizer { openApi ->
            converter.removeNullability(openApi)
            allowNullInNullableEnums(openApi)
        }
}

/** ObjectNode, the JSON tree of the PATCH bodies, as a plain object: never introspected ([OpenApiConfiguration.jsonTreeAsObject]). */
private object JsonTreeAsObject : ModelConverter {
    override fun resolve(
        type: AnnotatedType,
        context: ModelConverterContext,
        chain: Iterator<ModelConverter>,
    ): SchemaModel<*>? =
        when {
            Json.mapper().constructType(type.type).rawClass == ObjectNode::class.java -> ObjectSchema()
            chain.hasNext() -> chain.next().resolve(type, context, chain)
            else -> null
        }
}

/** Security scheme of the operations that need a Firebase ID token. */
const val BEARER_AUTH = "bearerAuth"

/** Security scheme of the internal operations, read by the public pages only (M2-19 spec, section 7.1). */
const val INTERNAL_TOKEN_AUTH = "internalToken"

/** Media type of the error responses, for the OpenAPI annotations of the controllers. */
const val PROBLEM_JSON = "application/problem+json"

/** The 401 of an operation that needs a Firebase ID token. */
const val UNAUTHENTICATED_DESCRIPTION =
    "No Firebase ID token, or an invalid one (expired, wrong project, bad signature...). The reason is not given."

/** The 503 of an operation that needs a Firebase ID token. */
const val SIGN_IN_UNAVAILABLE_DESCRIPTION =
    "The token could not be checked: Firebase's public keys are unavailable. Retry after the seconds in Retry-After."

/** The 403 of an operation that needs a role, read in the database. */
const val FORBIDDEN_DESCRIPTION = "The account does not hold the role of the operation (/problems/forbidden)"

/** RFC 9457 problem details as returned by [ApiExceptionHandler]. Documentation only: the handler builds them. */
@Schema(name = "Problem", description = "RFC 9457 problem details")
data class Problem(
    @Schema(description = "Problem type", example = "/problems/invalid-parameter")
    val type: String,
    @Schema(example = "Invalid parameter")
    val title: String,
    @Schema(description = "HTTP status code", example = "400")
    val status: Int,
    @Schema(description = "Human-readable explanation", example = "limit: must be between 1 and 50")
    val detail: String?,
    @Schema(description = "Path of the request", example = "/api/v1/cemeteries")
    val instance: String?,
    @Schema(description = "Invalid parameters, query, path or body fields (type /problems/invalid-parameter only)")
    val errors: List<ParameterError>?,
)
