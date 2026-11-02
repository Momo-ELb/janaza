package be.mazipro.janaza.api

import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.springframework.beans.TypeMismatchException
import org.springframework.core.MethodParameter
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.core.AuthenticationException
import org.springframework.web.HttpMediaTypeNotAcceptableException
import org.springframework.web.HttpMediaTypeNotSupportedException
import org.springframework.web.HttpRequestMethodNotSupportedException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.context.request.ServletWebRequest
import org.springframework.web.context.request.WebRequest
import org.springframework.web.method.annotation.HandlerMethodValidationException
import org.springframework.web.servlet.HandlerMapping
import org.springframework.web.servlet.NoHandlerFoundException
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler
import org.springframework.web.servlet.resource.NoResourceFoundException
import tools.jackson.databind.exc.InvalidNullException
import tools.jackson.databind.exc.MismatchedInputException
import java.net.URI

/** Request parameters (query, path or body fields) that are missing, malformed or inconsistent with the others. */
class InvalidParameterException(
    val errors: List<ParameterError>,
) : RuntimeException(errors.joinToString("; ") { "${it.parameter}: ${it.message}" }) {
    constructor(parameter: String, message: String) : this(listOf(ParameterError(parameter, message)))

    init {
        require(errors.isNotEmpty()) { "at least one invalid parameter" }
    }

    /** The first invalid parameter. */
    val parameter: String get() = errors.first().parameter
}

/** The requested resource does not exist. [message] is the detail of the problem: a fixed text, never a value received. */
class NotFoundException(
    message: String,
) : RuntimeException(message)

/**
 * The resource existed and was withdrawn on purpose (ADR 0005, point 3: the page of a withdrawn announcement, until its
 * end). [message] is the detail of the problem: a fixed text, never a value received.
 */
class GoneException(
    message: String,
) : RuntimeException(message)

/** The request body is larger than the endpoint accepts. */
class ContentTooLargeException(
    val maxBytes: Int,
) : RuntimeException("The request body must not exceed $maxBytes bytes")

/**
 * Too many requests on an endpoint: the client may retry after [retryAfterSeconds]. [properties] are extensions of the
 * problem (RFC 9457, section 3.2), fixed by the API, never a value received: the teamContact of the report route (S4).
 */
class TooManyRequestsException(
    val retryAfterSeconds: Long,
    message: String,
    val properties: Map<String, Any> = emptyMap(),
) : RuntimeException(message)

/** The request needs a valid Firebase ID token. Why a token was refused is logged, never returned (StageKamp ADR 0006). */
class UnauthenticatedException : RuntimeException("This operation requires a valid Firebase ID token in an Authorization: Bearer header")

/** A service the request depends on is unavailable: the client may retry after [retryAfterSeconds]. */
class ServiceUnavailableException(
    val retryAfterSeconds: Long,
    message: String,
) : RuntimeException(message)

/** The request firewall refused the request: a suspicious path or an unknown HTTP method. */
class RejectedRequestException : RuntimeException("The request is malformed: its method or its URL is not accepted")

/**
 * The account of the request does not hold the role of the route (M2-15 spec, section 4.3): an admin route without
 * `is_admin`, a publisher route without an active publisher row. The detail is fixed: it never says which role is missing.
 */
class ForbiddenException : RuntimeException(FORBIDDEN_DETAIL) {
    companion object {
        const val FORBIDDEN_DETAIL = "Your account does not have access to this resource"
    }
}

/**
 * A publisher without the team's confirmation (`trusted_at`) asks for a real announcement (E1; ADR 0003, point 5): it
 * makes the test announcement with the team first. The detail is fixed.
 */
class PublisherNotConfirmedException : RuntimeException(DETAIL) {
    companion object {
        const val DETAIL = "Make the test announcement with the team first"
    }
}

/**
 * The action is impossible in the current state of the resource (M2-15 spec, section 4.3). [message] is the detail of the
 * problem: a fixed text per case, never a value received.
 */
class ConflictException(
    message: String,
) : RuntimeException(message)

/** A per-account limit is reached: the request would go beyond it. */
class LimitReachedException(
    message: String,
) : RuntimeException(message)

data class ParameterError(
    val parameter: String,
    val message: String,
)

/**
 * Errors as RFC 9457 problem details (application/problem+json), with one handler per problem type. Every problem that
 * Spring MVC would build itself gets a type of the API and a fixed title and detail, never Spring's own message (M2-13,
 * section 8): the body holds type, title, status, detail and instance, plus errors on a 400. Any other exception is a 500
 * with a fixed detail, logged without its message (ADR 0003, point 1; M2-14 spec, section 6).
 */
@Suppress("TooManyFunctions")
@RestControllerAdvice
class ApiExceptionHandler : ResponseEntityExceptionHandler() {
    @ExceptionHandler(InvalidParameterException::class)
    fun handleInvalidParameter(exception: InvalidParameterException): ProblemDetail = invalidParameters(exception.errors)

    @ExceptionHandler(NotFoundException::class)
    fun handleNotFound(exception: NotFoundException): ProblemDetail = notFound(exception.message.orEmpty())

    @ExceptionHandler(GoneException::class)
    fun handleGone(exception: GoneException): ProblemDetail = problem(HttpStatus.GONE, GONE_TYPE, "Gone", exception.message.orEmpty())

    @ExceptionHandler(ContentTooLargeException::class)
    fun handleContentTooLarge(exception: ContentTooLargeException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.CONTENT_TOO_LARGE, exception.message.orEmpty()).apply {
            type = CONTENT_TOO_LARGE_TYPE
            title = "Content too large"
        }

    @ExceptionHandler(TooManyRequestsException::class)
    fun handleTooManyRequests(exception: TooManyRequestsException): ResponseEntity<ProblemDetail> =
        ResponseEntity
            .status(HttpStatus.TOO_MANY_REQUESTS)
            .header(HttpHeaders.RETRY_AFTER, exception.retryAfterSeconds.toString())
            .body(
                ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, exception.message.orEmpty()).apply {
                    type = TOO_MANY_REQUESTS_TYPE
                    title = "Too many requests"
                    exception.properties.forEach(::setProperty)
                },
            )

    @ExceptionHandler(UnauthenticatedException::class)
    fun handleUnauthenticated(exception: UnauthenticatedException): ResponseEntity<ProblemDetail> =
        ResponseEntity
            .status(HttpStatus.UNAUTHORIZED)
            .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
            .body(
                ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, exception.message.orEmpty()).apply {
                    type = UNAUTHENTICATED_TYPE
                    title = "Unauthenticated"
                },
            )

    @ExceptionHandler(RejectedRequestException::class)
    fun handleRejectedRequest(
        exception: RejectedRequestException,
        request: HttpServletRequest,
    ): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.message.orEmpty()).apply {
            type = REQUEST_REJECTED_TYPE
            title = "Request rejected"
            instance = uriReference(request.requestURI)
        }

    @ExceptionHandler(ForbiddenException::class)
    fun handleForbidden(exception: ForbiddenException): ProblemDetail =
        problem(HttpStatus.FORBIDDEN, FORBIDDEN_TYPE, "Forbidden", exception.message.orEmpty())

    @ExceptionHandler(PublisherNotConfirmedException::class)
    fun handlePublisherNotConfirmed(exception: PublisherNotConfirmedException): ProblemDetail =
        problem(HttpStatus.FORBIDDEN, PUBLISHER_NOT_CONFIRMED_TYPE, "Publisher not confirmed", exception.message.orEmpty())

    @ExceptionHandler(ConflictException::class)
    fun handleConflict(exception: ConflictException): ProblemDetail =
        problem(HttpStatus.CONFLICT, CONFLICT_TYPE, "Conflict", exception.message.orEmpty())

    @ExceptionHandler(LimitReachedException::class)
    fun handleLimitReached(exception: LimitReachedException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, exception.message.orEmpty()).apply {
            type = LIMIT_REACHED_TYPE
            title = "Limit reached"
        }

    @ExceptionHandler(ServiceUnavailableException::class)
    fun handleServiceUnavailable(exception: ServiceUnavailableException): ResponseEntity<ProblemDetail> =
        ResponseEntity
            .status(HttpStatus.SERVICE_UNAVAILABLE)
            .header(HttpHeaders.RETRY_AFTER, exception.retryAfterSeconds.toString())
            .body(
                ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, exception.message.orEmpty()).apply {
                    type = SERVICE_UNAVAILABLE_TYPE
                    title = "Service unavailable"
                },
            )

    /**
     * Any exception that no other handler answers: a 500 with a fixed detail. The log keeps the classes, the SQLSTATE,
     * the constraint and the code location, never a message: a violated constraint or a converter may quote a name or a
     * comment. Spring Security's exceptions go on to its own filters.
     */
    @ExceptionHandler(Exception::class)
    fun handleUnexpected(
        exception: Exception,
        request: HttpServletRequest,
    ): ProblemDetail {
        if (exception is AccessDeniedException || exception is AuthenticationException) throw exception
        return internalError(exception, request)
    }

    /**
     * Spring MVC's own server errors (a body it cannot write, a parameter it cannot convert, a path variable missing from
     * the route, a return value that breaks its constraints) get the same problem as any unexpected exception: their
     * message names types, values or converters (M2-12 and M2-14 amendments of 2026-10-29). The client errors keep
     * Spring's handling, and so their own handlers above.
     */
    override fun handleExceptionInternal(
        ex: Exception,
        body: Any?,
        headers: HttpHeaders,
        statusCode: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        val servletRequest = (request as? ServletWebRequest)?.request
        if (!statusCode.is5xxServerError || servletRequest == null) {
            return super.handleExceptionInternal(ex, body, headers, statusCode, request)
        }
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(internalError(ex, servletRequest))
    }

    /** The 500 problem, with a fixed detail; the log says where and what, never a message. */
    private fun internalError(
        exception: Exception,
        request: HttpServletRequest,
    ): ProblemDetail {
        // The route pattern, not the path: a path may hold a value.
        val route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE) ?: "an unmapped route"
        log.error("Unexpected error on {} {}: {}", request.method, route, describeSafely(exception))
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, INTERNAL_ERROR_TYPE, "Internal error", INTERNAL_ERROR_DETAIL)
    }

    // Query parameters bound to an object (e.g. lat=abc) end up here.
    override fun handleMethodArgumentNotValid(
        ex: MethodArgumentNotValidException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any> =
        ResponseEntity
            .badRequest()
            .body(invalidParameters(ex.bindingResult.fieldErrors.map { ParameterError(it.field, "invalid value") }))

    // Path variables and request parameters bound one by one (e.g. /cemeteries/not-a-uuid, an unknown enum value).
    override fun handleTypeMismatch(
        ex: TypeMismatchException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any> =
        ResponseEntity
            .badRequest()
            .body(invalidParameters(listOf(ParameterError(ex.propertyName ?: "parameter", invalidValue(ex.requiredType)))))

    // A JSON body field of the wrong type or missing is reported on that field; any other unreadable body on "body".
    override fun handleHttpMessageNotReadable(
        ex: HttpMessageNotReadableException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any> {
        val mismatch = ex.cause as? MismatchedInputException
        val field =
            mismatch
                ?.path
                ?.joinToString("") { reference -> reference.propertyName?.let { ".$it" } ?: "[${reference.index}]" }
                ?.removePrefix(".")
        val error =
            when {
                mismatch == null || field.isNullOrEmpty() -> ParameterError("body", "must be a well-formed JSON object")
                mismatch is InvalidNullException -> ParameterError(field, "is required")
                else -> ParameterError(field, invalidValue(mismatch.targetType))
            }
        return ResponseEntity.badRequest().body(invalidParameters(listOf(error)))
    }

    // A required query parameter that the request leaves out, or sends empty.
    override fun handleMissingServletRequestParameter(
        ex: MissingServletRequestParameterException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any> = ResponseEntity.badRequest().body(invalidParameters(listOf(ParameterError(ex.parameterName, "is required"))))

    // Request parameters that a validation annotation of the controller method refuses (@Min, @Pattern...), each reported
    // on its own name. A return value that breaks its constraints is a server error: Spring's 500 stays.
    override fun handleHandlerMethodValidationException(
        ex: HandlerMethodValidationException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any>? {
        if (ex.isForReturnValue) return super.handleHandlerMethodValidationException(ex, headers, status, request)
        val errors =
            ex.parameterValidationResults
                .map { ParameterError(requestName(it.methodParameter), "invalid value") }
                .distinct()
                .ifEmpty { listOf(ParameterError("parameters", "invalid value")) }
        return ResponseEntity.badRequest().body(invalidParameters(errors))
    }

    // A method that an existing route does not accept. Spring's Allow header is kept; the detail does not repeat the method.
    override fun handleHttpRequestMethodNotSupported(
        ex: HttpRequestMethodNotSupportedException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any> =
        ResponseEntity
            .status(HttpStatus.METHOD_NOT_ALLOWED)
            .headers(headers)
            .body(problem(HttpStatus.METHOD_NOT_ALLOWED, METHOD_NOT_ALLOWED_TYPE, "Method not allowed", METHOD_NOT_ALLOWED_DETAIL))

    // An Accept header without JSON. The problem itself is application/problem+json whatever the client accepts.
    override fun handleHttpMediaTypeNotAcceptable(
        ex: HttpMediaTypeNotAcceptableException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any> =
        ResponseEntity
            .status(HttpStatus.NOT_ACCEPTABLE)
            .contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(problem(HttpStatus.NOT_ACCEPTABLE, NOT_ACCEPTABLE_TYPE, "Not acceptable", NOT_ACCEPTABLE_DETAIL))

    // A request body in another format than JSON. Accept says which one the API reads, not the list of Spring's converters.
    override fun handleHttpMediaTypeNotSupported(
        ex: HttpMediaTypeNotSupportedException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any> =
        ResponseEntity
            .status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
            .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
            .body(
                problem(
                    HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    UNSUPPORTED_MEDIA_TYPE_TYPE,
                    "Unsupported media type",
                    UNSUPPORTED_MEDIA_TYPE_DETAIL,
                ),
            )

    // An unknown route, whatever its method: the static resource handler answers every path that no controller maps, and
    // Spring's own problem would name it ("No static resource ...").
    override fun handleNoResourceFoundException(
        ex: NoResourceFoundException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any> = unknownRoute(headers)

    // An unknown route when no handler at all matches the path (without the static resource handler).
    override fun handleNoHandlerFoundException(
        ex: NoHandlerFoundException,
        headers: HttpHeaders,
        status: HttpStatusCode,
        request: WebRequest,
    ): ResponseEntity<Any> = unknownRoute(headers)

    private fun unknownRoute(headers: HttpHeaders): ResponseEntity<Any> =
        ResponseEntity.status(HttpStatus.NOT_FOUND).headers(headers).body(notFound(UNKNOWN_ROUTE_DETAIL))

    private fun problem(
        status: HttpStatus,
        type: URI,
        title: String,
        detail: String,
    ): ProblemDetail =
        ProblemDetail.forStatusAndDetail(status, detail).apply {
            this.type = type
            this.title = title
        }

    /** The name a client sends a parameter under: the name of its annotation, or else the name in the code. */
    private fun requestName(parameter: MethodParameter): String {
        val annotated =
            parameter.getParameterAnnotation(RequestParam::class.java)?.let { it.name.ifEmpty { it.value } }
                ?: parameter.getParameterAnnotation(PathVariable::class.java)?.let { it.name.ifEmpty { it.value } }
        return annotated?.ifEmpty { null } ?: parameter.parameterName ?: "parameter"
    }

    private fun notFound(detail: String): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, detail).apply {
            type = NOT_FOUND_TYPE
            title = "Not found"
        }

    /**
     * [path] as a URI reference. Spring would fill the instance in with the request URI as it is, which fails, and loses
     * the problem, on the path "//" (an empty authority) that the firewall refuses: RFC 3986 (section 5.2.4) writes it
     * "/.//".
     */
    private fun uriReference(path: String): URI? = runCatching { URI(path) }.recoverCatching { URI("/.$path") }.getOrNull()

    private fun invalidValue(type: Class<*>?): String =
        when {
            type?.enumConstants != null -> "must be one of ${type.enumConstants.joinToString()}"
            type == Boolean::class.javaObjectType || type == Boolean::class.javaPrimitiveType -> "must be true or false"
            else -> "invalid value"
        }

    private fun invalidParameters(errors: List<ParameterError>): ProblemDetail =
        ProblemDetail
            .forStatusAndDetail(HttpStatus.BAD_REQUEST, errors.joinToString("; ") { "${it.parameter}: ${it.message}" })
            .apply {
                type = INVALID_PARAMETER_TYPE
                title = "Invalid parameter"
                setProperty("errors", errors)
            }

    companion object {
        val INVALID_PARAMETER_TYPE: URI = URI.create("/problems/invalid-parameter")
        val NOT_FOUND_TYPE: URI = URI.create("/problems/not-found")
        val GONE_TYPE: URI = URI.create("/problems/gone")
        val CONTENT_TOO_LARGE_TYPE: URI = URI.create("/problems/content-too-large")
        val TOO_MANY_REQUESTS_TYPE: URI = URI.create("/problems/too-many-requests")
        val UNAUTHENTICATED_TYPE: URI = URI.create("/problems/unauthenticated")
        val FORBIDDEN_TYPE: URI = URI.create("/problems/forbidden")
        val PUBLISHER_NOT_CONFIRMED_TYPE: URI = URI.create("/problems/publisher-not-confirmed")
        val CONFLICT_TYPE: URI = URI.create("/problems/conflict")
        val LIMIT_REACHED_TYPE: URI = URI.create("/problems/limit-reached")
        val REQUEST_REJECTED_TYPE: URI = URI.create("/problems/request-rejected")
        val SERVICE_UNAVAILABLE_TYPE: URI = URI.create("/problems/service-unavailable")
        val METHOD_NOT_ALLOWED_TYPE: URI = URI.create("/problems/method-not-allowed")
        val NOT_ACCEPTABLE_TYPE: URI = URI.create("/problems/not-acceptable")
        val UNSUPPORTED_MEDIA_TYPE_TYPE: URI = URI.create("/problems/unsupported-media-type")
        val INTERNAL_ERROR_TYPE: URI = URI.create("/problems/internal-error")

        /** The detail of the not-found problem for a URL that no route maps, whatever the method. */
        const val UNKNOWN_ROUTE_DETAIL = "No resource exists at this URL"

        const val METHOD_NOT_ALLOWED_DETAIL = "This URL does not accept this HTTP method"
        const val NOT_ACCEPTABLE_DETAIL = "This resource is only available as application/json"
        const val UNSUPPORTED_MEDIA_TYPE_DETAIL = "The request body must be application/json"
        const val INTERNAL_ERROR_DETAIL = "An unexpected error occurred"

        private val log = LoggerFactory.getLogger(ApiExceptionHandler::class.java)
    }
}
