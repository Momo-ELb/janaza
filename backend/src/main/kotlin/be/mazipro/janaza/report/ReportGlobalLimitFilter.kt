package be.mazipro.janaza.report

import be.mazipro.janaza.announcement.lifecycle.AnnouncementRepository
import be.mazipro.janaza.api.TooManyRequestsException
import be.mazipro.janaza.api.describeSafely
import jakarta.servlet.FilterChain
import jakarta.servlet.ReadListener
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.servlet.HandlerExceptionResolver
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.SequenceInputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.time.Clock

/**
 * The global bucket of a report request ([ReportBuckets]), and the short id of the live announcement it names when that
 * bucket is [ReportBucket.ANNOUNCEMENT]: [ReportRateLimiter] counts each short id there at most 20 times an hour. Never
 * logged: the short id opens the page of an announcement (ADR 0005).
 */
class ReportClassification(
    val bucket: ReportBucket,
    val announcementShortId: String? = null,
) {
    companion object {
        val OTHER = ReportClassification(ReportBucket.OTHER)
    }
}

/**
 * Chooses the global bucket of a report request from the first bytes of its body (S4, P9; M2-18 and M2-19 spec, section
 * 10.3; privacy review of M2-23, M1), for a JSON object whose announcementShortId, at its first level, names a published,
 * live announcement, found by the unique index of the short ids: [ReportBucket.MASKING] for a valid NAME_WITHOUT_CONSENT
 * (bound and checked as the controller does) on an announcement whose name is still shown, [ReportBucket.ANNOUNCEMENT]
 * otherwise. Anything else, an unknown or invented short id included, goes to [ReportBucket.OTHER]: a script that sends
 * well-formed ids does not empty the buckets of the families. Nothing is logged but the safe description of an
 * unexpected failure, which classifies the request as [ReportBucket.OTHER] (M4); the body is never kept.
 */
@Component
class ReportBuckets(
    private val jsonMapper: JsonMapper,
    private val announcements: AnnouncementRepository,
    private val clock: Clock,
) {
    @Suppress("TooGenericExceptionCaught") // A failure, of the database or a bug, must not escape the filter (M4).
    fun classify(
        contentType: String?,
        body: ByteArray,
    ): ReportClassification =
        try {
            classifyJson(contentType, body)
        } catch (exception: RuntimeException) {
            // Outside the DispatcherServlet: the API's handler would not see it, Tomcat would log its message. The service
            // meets the same failure, which then goes through the handler (500 without detail).
            log.error("report.classify failed, counted in the other bucket: {}", describeSafely(exception))
            ReportClassification.OTHER
        }

    private fun classifyJson(
        contentType: String?,
        body: ByteArray,
    ): ReportClassification {
        val node = jsonObject(contentType, body)
        val shortId =
            node
                ?.get("announcementShortId")
                ?.takeIf { it.isString }
                ?.asString()
                ?.takeIf { SHORT_ID.matches(it) }
        return if (node == null || shortId == null) ReportClassification.OTHER else classifyLive(node, shortId)
    }

    /** A request on [shortId], by the state of that announcement: not live, its name shown, or anonymous. */
    private fun classifyLive(
        node: JsonNode,
        shortId: String,
    ): ReportClassification {
        val nameShown = announcements.nameShownIfLive(shortId, clock.instant())
        return when {
            nameShown == null -> ReportClassification.OTHER
            nameShown && masks(node) -> ReportClassification(ReportBucket.MASKING)
            else -> ReportClassification(ReportBucket.ANNOUNCEMENT, shortId)
        }
    }

    /** The JSON object of a JSON body, or null. */
    private fun jsonObject(
        contentType: String?,
        body: ByteArray,
    ): JsonNode? =
        try {
            body.takeIf { isJson(contentType) }?.let(jsonMapper::readTree)?.takeIf { it.isObject }
        } catch (_: JacksonException) {
            null
        }

    /** True when [node], bound as the controller binds it, is a NAME_WITHOUT_CONSENT without any format error. */
    private fun masks(node: JsonNode): Boolean {
        val request =
            try {
                jsonMapper.treeToValue(node, ReportRequest::class.java)
            } catch (_: JacksonException) {
                return false
            }
        return request.knownType() == ReportType.NAME_WITHOUT_CONSENT && request.formatErrors().isEmpty()
    }

    /** True for the media types that Spring MVC reads as JSON: application/json and application/\*+json. */
    private fun isJson(contentType: String?): Boolean {
        val type = contentType?.let { runCatching { MediaType.parseMediaType(it) }.getOrNull() } ?: return false
        return type.isCompatibleWith(MediaType.APPLICATION_JSON) || type.isCompatibleWith(JSON_SUFFIX)
    }

    private companion object {
        val SHORT_ID = Regex("^[0-9A-Za-z]{10}$")
        val JSON_SUFFIX: MediaType = MediaType.parseMediaType("application/*+json")
    }
}

/**
 * Counts every request on the report endpoint against the global limit of its bucket, before anything else reads it
 * (M2-14 amendment of 2026-10-29, point 5; S4): a malformed JSON, an unknown type, a body too large (413) or in another
 * format (415) costs a token like a valid report, so that a flood of broken requests stops here too. To choose the bucket,
 * it reads at most [ReportWebConfiguration.MAX_BODY_BYTES] + 1 bytes into memory, then replays them ahead of the rest of
 * the body: the body limit that follows still answers 413 beyond [ReportWebConfiguration.MAX_BODY_BYTES]. Beyond the
 * limit, the 429 problem detail, with the teamContact of the team, is rendered by the API's exception handler through
 * [exceptionResolver].
 */
class ReportGlobalLimitFilter(
    private val rateLimiter: ReportRateLimiter,
    private val buckets: ReportBuckets,
    private val exceptionResolver: HandlerExceptionResolver,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val limit = ReportWebConfiguration.MAX_BODY_BYTES
        val declaredTooLarge = request.contentLengthLong > limit
        val prefix = if (declaredTooLarge) ByteArray(0) else request.inputStream.readNBytes(limit + 1)
        val classification =
            if (declaredTooLarge || prefix.size > limit) ReportClassification.OTHER else buckets.classify(request.contentType, prefix)
        try {
            rateLimiter.acquireGlobal(classification.bucket, classification.announcementShortId)
        } catch (exception: TooManyRequestsException) {
            exceptionResolver.resolveException(request, response, null, exception)
            return
        }
        filterChain.doFilter(if (declaredTooLarge) request else ReplayedBodyRequest(request, prefix), response)
    }

    /** The request whose first bytes were read: they come again, followed by the rest of the body. */
    private class ReplayedBodyRequest(
        request: HttpServletRequest,
        prefix: ByteArray,
    ) : HttpServletRequestWrapper(request) {
        private val stream: ServletInputStream by lazy {
            ReplayedStream(
                SequenceInputStream(ByteArrayInputStream(prefix), request.inputStream),
            )
        }

        override fun getInputStream(): ServletInputStream = stream

        override fun getReader(): BufferedReader {
            val charset = characterEncoding?.let(Charset::forName) ?: StandardCharsets.UTF_8
            return BufferedReader(InputStreamReader(stream, charset))
        }
    }

    private class ReplayedStream(
        private val stream: InputStream,
    ) : ServletInputStream() {
        private var finished = false

        override fun read(): Int = stream.read().also { finished = it < 0 }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int = stream.read(buffer, offset, length).also { finished = it < 0 }

        override fun isFinished(): Boolean = finished

        override fun isReady(): Boolean = true

        override fun setReadListener(listener: ReadListener) = throw UnsupportedOperationException("blocking reads only")
    }
}

private val log = LoggerFactory.getLogger(ReportBuckets::class.java)
