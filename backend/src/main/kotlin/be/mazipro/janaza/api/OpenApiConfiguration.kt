package be.mazipro.janaza.api

import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.security.SecurityScheme
import org.springdoc.core.customizers.OpenApiCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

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
                            "Read operations are public; the account operations (/api/v1/me) " +
                            "need the Firebase ID token of the signed-in user (bearerAuth).",
                    ),
            ).components(
                Components().addSecuritySchemes(
                    BEARER_AUTH,
                    SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description(
                            "Firebase ID token of the signed-in user, in an Authorization: Bearer header. " +
                                "Read on the account operations only: the public operations ignore the header.",
                        ),
                ),
            )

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

/** Security scheme of the operations that need a Firebase ID token. */
const val BEARER_AUTH = "bearerAuth"

/** Media type of the error responses, for the OpenAPI annotations of the controllers. */
const val PROBLEM_JSON = "application/problem+json"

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
