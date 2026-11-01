package be.mazipro.janaza.api

import be.mazipro.janaza.PostgisIntegrationTest
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MockMvcResultMatchersDsl
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import tools.jackson.databind.exc.InvalidNullException
import tools.jackson.databind.json.JsonMapper
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A marker in the message of an unexpected exception: it must never reach a log (ADR 0003, point 1). */
private const val SECRET = "Fictif-Commentaire-Secret"

/**
 * Errors as RFC 9457 problem details (CLAUDE.md, API conventions), rendered by the application's [ApiExceptionHandler]
 * with its JSON settings (strict scalars and enums). The requests go to [Probe], a controller of this test only.
 */
@ExtendWith(OutputCaptureExtension::class)
class ApiExceptionHandlerTests
    @Autowired
    constructor(
        handler: ApiExceptionHandler,
        @Qualifier("requestMappingHandlerAdapter") adapter: RequestMappingHandlerAdapter,
        @Qualifier("requestMappingHandlerMapping") private val handlerMapping: RequestMappingHandlerMapping,
        private val jsonMapper: JsonMapper,
    ) : PostgisIntegrationTest() {
        private val mockMvc: MockMvc =
            MockMvcBuilders
                .standaloneSetup(Probe())
                .setControllerAdvice(handler)
                .setMessageConverters(*adapter.messageConverters.toTypedArray())
                .build()

        @Test
        fun `keeps the probe controller out of the application`() {
            val paths = handlerMapping.handlerMethods.keys.flatMap { it.patternValues }

            assertFalse(paths.any { it.startsWith("/probe") }, "$paths")
        }

        @Test
        fun `answers invalid parameters with 400 and the list of errors`() {
            problem(mockMvc.get("/probe/throw/invalid-parameter"), 400, "/problems/invalid-parameter", "Invalid parameter") {
                jsonPath("$.detail") { value("limit: must be between 1 and 50; cursor: unknown or corrupted cursor") }
                jsonPath("$.errors[0].parameter") { value("limit") }
                jsonPath("$.errors[0].message") { value("must be between 1 and 50") }
                jsonPath("$.errors[1].parameter") { value("cursor") }
            }
        }

        @Test
        fun `answers the domain exceptions with their status and problem type`() {
            problem(mockMvc.get("/probe/throw/not-found"), 404, "/problems/not-found", "Not found") {
                jsonPath("$.detail") { value("No cemetery with this key") }
            }
            problem(mockMvc.get("/probe/throw/content-too-large"), 413, "/problems/content-too-large", "Content too large") {
                jsonPath("$.detail") { value("The request body must not exceed 4096 bytes") }
            }
            problem(mockMvc.get("/probe/throw/limit-reached"), 409, "/problems/limit-reached", "Limit reached")
            problem(
                mockMvc.get("/probe/throw/publisher-not-confirmed"),
                403,
                "/problems/publisher-not-confirmed",
                "Publisher not confirmed",
            ) {
                jsonPath("$.detail") { value("Make the test announcement with the team first") }
            }
            problem(mockMvc.get("/probe/throw/rejected"), 400, "/problems/request-rejected", "Request rejected")
        }

        @Test
        fun `answers a URL that no handler maps with the not-found problem, without Spring's message`() {
            listOf(mockMvc.get("/probe/no-such-route"), mockMvc.post("/no-such-route")).forEach { result ->
                problem(result, 404, "/problems/not-found", "Not found") {
                    jsonPath("$.detail") { value("No resource exists at this URL") }
                }
            }
        }

        @Test
        fun `tells when to retry a refused or unavailable request`() {
            problem(mockMvc.get("/probe/throw/too-many-requests"), 429, "/problems/too-many-requests", "Too many requests") {
                header { string(HttpHeaders.RETRY_AFTER, "30") }
            }
            problem(mockMvc.get("/probe/throw/service-unavailable"), 503, "/problems/service-unavailable", "Service unavailable") {
                header { string(HttpHeaders.RETRY_AFTER, "60") }
            }
        }

        @Test
        fun `M2-14 R4 answers any other exception with a 500 without detail, logged without its message`(output: CapturedOutput) {
            problem(mockMvc.get("/probe/throw/$SECRET"), 500, "/problems/internal-error", "Internal error") {
                jsonPath("$.detail") { value("An unexpected error occurred") }
                jsonPath("$.instance") { value("/probe/throw/$SECRET") }
                content { string(not(containsString("IllegalArgumentException"))) }
            }

            val logged = output.out.lines().single { "Unexpected error on GET" in it }
            assertTrue("/probe/throw/{problem}: java.lang.IllegalArgumentException" in logged, logged)
            assertTrue("at be.mazipro.janaza.api.ApiExceptionHandlerTests" in logged, logged)
            assertFalse(SECRET in output.toString(), "the message of the exception never reaches a log")
        }

        @Test
        fun `M2-12 M2-14 answers Spring's own server errors with the same 500, logged without their message`(output: CapturedOutput) {
            val cases =
                mapOf(
                    // HttpMessageNotWritableException: the body cannot be written; its message quotes the cause's.
                    "/probe/not-writable" to "org.springframework.http.converter.HttpMessageNotWritableException",
                    // ConversionNotSupportedException: no converter from the text of the parameter to its type.
                    "/probe/not-convertible?value=$SECRET" to
                        "org.springframework.web.method.annotation.MethodArgumentConversionNotSupportedException",
                    // MissingPathVariableException: the method names a path variable that its route does not have.
                    "/probe/missing-variable/x" to "org.springframework.web.bind.MissingPathVariableException",
                )

            cases.forEach { (path, exception) ->
                problem(mockMvc.get(path), 500, "/problems/internal-error", "Internal error") {
                    jsonPath("$.detail") { value("An unexpected error occurred") }
                    jsonPath("$.length()") { value(5) }
                    content { string(not(containsString("Exception"))) }
                    content { string(not(containsString(SECRET))) }
                }
                val logged = output.out.lines().last { "Unexpected error on GET" in it }
                assertTrue(exception in logged, logged)
            }
            assertFalse(SECRET in output.toString(), "the message of the exception never reaches a log")
        }

        @Test
        fun `asks for a bearer token on 401`() {
            problem(mockMvc.get("/probe/throw/unauthenticated"), 401, "/problems/unauthenticated", "Unauthenticated") {
                header { string(HttpHeaders.WWW_AUTHENTICATE, "Bearer") }
            }
        }

        @Test
        fun `reports a path variable or a request parameter of the wrong type on that parameter`() {
            invalid(mockMvc.get("/probe/items/not-a-uuid"), "id", "invalid value")
            invalid(mockMvc.get("/probe/items") { param("kind", "XYZ") }, "kind", "must be one of PLACE, TIME")
            invalid(
                mockMvc.get("/probe/items") {
                    param("kind", "PLACE")
                    param("verified", "maybe")
                },
                "verified",
                "must be true or false",
            )
        }

        @Test
        fun `reports query parameters bound to an object on each invalid field`() {
            invalid(mockMvc.get("/probe/search") { param("limit", "abc") }, "limit", "invalid value")
        }

        @Test
        fun `reports an unreadable body on the body`() {
            invalid(post("not json"), "body", "must be a well-formed JSON object")
            invalid(post("[]"), "body", "must be a well-formed JSON object")
        }

        @Test
        fun `reports a missing or null required field as required`() {
            invalid(post("{}"), "name", "is required")
            invalid(post("""{"name": null}"""), "name", "is required")
            invalid(post("""{"name": "Fictif", "items": [{}]}"""), "items[0].label", "is required")
        }

        @Test
        fun `M2-18 JsonSetter nulls FAIL refuses null on an optional Kotlin property, answered 400 on it (StageKamp PATCH)`() {
            val refused = assertFailsWith<InvalidNullException> { jsonMapper.readValue("""{"x": null}""", PatchBody::class.java) }
            assertEquals("x", refused.propertyName?.simpleName)
            assertEquals(PatchBody(), jsonMapper.readValue("{}", PatchBody::class.java))
            assertEquals(PatchBody("Fictif"), jsonMapper.readValue("""{"x": "Fictif"}""", PatchBody::class.java))

            invalid(
                mockMvc.post("/probe/patch") {
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"x": null}"""
                },
                "x",
                "is required",
            )
        }

        @Test
        fun `refuses scalars of another JSON type instead of converting them`() {
            invalid(post("""{"name": 42}"""), "name", "invalid value")
            invalid(post("""{"name": true}"""), "name", "invalid value")
            invalid(post("""{"name": "Fictif", "count": "3"}"""), "count", "invalid value")
            invalid(post("""{"name": "Fictif", "verified": "true"}"""), "verified", "must be true or false")
            invalid(post("""{"name": "Fictif", "verified": 1}"""), "verified", "must be true or false")
        }

        @Test
        fun `accepts an enum by name only`() {
            invalid(post("""{"name": "Fictif", "kind": "XYZ"}"""), "kind", "must be one of PLACE, TIME")
            invalid(post("""{"name": "Fictif", "kind": 1}"""), "kind", "must be one of PLACE, TIME")
            post("""{"name": "Fictif", "kind": "TIME", "count": 3, "verified": true}""").andExpect {
                status { isOk() }
                jsonPath("$.kind") { value("TIME") }
                jsonPath("$.count") { value(3) }
            }
        }

        private fun post(body: String): ResultActionsDsl =
            mockMvc.post("/probe/body") {
                contentType = MediaType.APPLICATION_JSON
                content = body
            }

        private fun invalid(
            result: ResultActionsDsl,
            parameter: String,
            message: String,
        ) {
            problem(result, 400, "/problems/invalid-parameter", "Invalid parameter") {
                jsonPath("$.detail") { value("$parameter: $message") }
                jsonPath("$.errors.length()") { value(1) }
                jsonPath("$.errors[0].parameter") { value(parameter) }
                jsonPath("$.errors[0].message") { value(message) }
            }
        }

        private fun problem(
            result: ResultActionsDsl,
            status: Int,
            type: String,
            title: String,
            more: MockMvcResultMatchersDsl.() -> Unit = {},
        ) {
            result.andExpect {
                status { isEqualTo(status) }
                content { contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON) }
                jsonPath("$.type") { value(type) }
                jsonPath("$.title") { value(title) }
                jsonPath("$.status") { value(status) }
                more()
            }
        }

        enum class Kind { PLACE, TIME }

        data class Item(
            val label: String,
        )

        data class Body(
            val name: String,
            val count: Int = 0,
            val kind: Kind? = null,
            val verified: Boolean = false,
            val items: List<Item> = emptyList(),
        )

        data class Search(
            val limit: Int = 20,
        )

        /** An optional property that refuses null, as the PATCH bodies of StageKamp (AccountUpdate) declare it. */
        data class PatchBody(
            @JsonSetter(nulls = Nulls.FAIL)
            val x: String? = null,
        )

        /** Jackson cannot write it: its getter fails with a message that must reach neither the answer nor a log. */
        class NotWritable {
            @Suppress("unused")
            val value: String get() = throw IllegalStateException(SECRET)
        }

        /** No converter, editor nor String constructor: Spring cannot bind a request parameter to it. */
        data class NotConvertible(
            val first: Int,
            val second: Int,
        )

        /** Nested in a test class, so component scanning skips it: only the standalone MockMvc of this test maps it. */
        @RestController
        @RequestMapping("/probe")
        class Probe {
            @GetMapping("/throw/{problem}")
            fun fail(
                @PathVariable problem: String,
            ): Nothing =
                throw when (problem) {
                    "invalid-parameter" -> {
                        InvalidParameterException(
                            listOf(
                                ParameterError("limit", "must be between 1 and 50"),
                                ParameterError("cursor", "unknown or corrupted cursor"),
                            ),
                        )
                    }

                    "not-found" -> {
                        NotFoundException("No cemetery with this key")
                    }

                    "content-too-large" -> {
                        ContentTooLargeException(4096)
                    }

                    "too-many-requests" -> {
                        TooManyRequestsException(30, "Too many reports, retry later")
                    }

                    "unauthenticated" -> {
                        UnauthenticatedException()
                    }

                    "limit-reached" -> {
                        LimitReachedException("At most 5 devices per account")
                    }

                    "publisher-not-confirmed" -> {
                        PublisherNotConfirmedException()
                    }

                    "service-unavailable" -> {
                        ServiceUnavailableException(60, "The sign-in service is temporarily unavailable")
                    }

                    "rejected" -> {
                        RejectedRequestException()
                    }

                    else -> {
                        IllegalArgumentException(problem)
                    }
                }

            @GetMapping("/items/{id}")
            fun item(
                @PathVariable id: UUID,
            ): Map<String, Any> = mapOf("id" to id)

            @GetMapping("/items")
            fun items(
                @RequestParam kind: Kind,
                @RequestParam verified: Boolean = false,
            ): Map<String, Any> = mapOf("kind" to kind, "verified" to verified)

            @GetMapping("/search")
            fun search(search: Search): Search = search

            @PostMapping("/body")
            fun body(
                @RequestBody body: Body,
            ): Body = body

            @PostMapping("/patch")
            fun patch(
                @RequestBody body: PatchBody,
            ): PatchBody = body

            @GetMapping("/not-writable")
            fun notWritable(): NotWritable = NotWritable()

            @GetMapping("/not-convertible")
            fun notConvertible(
                @RequestParam value: NotConvertible,
            ): NotConvertible = value

            @GetMapping("/missing-variable/{id}")
            fun missingVariable(
                @PathVariable("other") other: String,
            ): String = other
        }
    }
