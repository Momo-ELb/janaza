package be.mazipro.janaza.api

import org.springframework.beans.TypeMismatchException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.context.request.WebRequest
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler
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

/** The requested resource does not exist. */
class NotFoundException(
    resource: String,
    id: Any,
) : RuntimeException("No $resource with id $id")

/** The request body is larger than the endpoint accepts. */
class ContentTooLargeException(
    val maxBytes: Int,
) : RuntimeException("The request body must not exceed $maxBytes bytes")

/** Too many requests on an endpoint: the client may retry after [retryAfterSeconds]. */
class TooManyRequestsException(
    val retryAfterSeconds: Long,
    message: String,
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

/** A per-account limit is reached: the request would go beyond it. */
class LimitReachedException(
    message: String,
) : RuntimeException(message)

data class ParameterError(
    val parameter: String,
    val message: String,
)

/** Errors as RFC 9457 problem details (application/problem+json), with one handler per problem type. */
@Suppress("TooManyFunctions")
@RestControllerAdvice
class ApiExceptionHandler : ResponseEntityExceptionHandler() {
    @ExceptionHandler(InvalidParameterException::class)
    fun handleInvalidParameter(exception: InvalidParameterException): ProblemDetail = invalidParameters(exception.errors)

    @ExceptionHandler(NotFoundException::class)
    fun handleNotFound(exception: NotFoundException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, exception.message.orEmpty()).apply {
            type = NOT_FOUND_TYPE
            title = "Not found"
        }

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
    fun handleRejectedRequest(exception: RejectedRequestException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.message.orEmpty()).apply {
            type = REQUEST_REJECTED_TYPE
            title = "Request rejected"
        }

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
        val CONTENT_TOO_LARGE_TYPE: URI = URI.create("/problems/content-too-large")
        val TOO_MANY_REQUESTS_TYPE: URI = URI.create("/problems/too-many-requests")
        val UNAUTHENTICATED_TYPE: URI = URI.create("/problems/unauthenticated")
        val LIMIT_REACHED_TYPE: URI = URI.create("/problems/limit-reached")
        val REQUEST_REJECTED_TYPE: URI = URI.create("/problems/request-rejected")
        val SERVICE_UNAVAILABLE_TYPE: URI = URI.create("/problems/service-unavailable")
    }
}
