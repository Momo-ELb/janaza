package be.mazipro.janaza.report

import be.mazipro.janaza.announcement.lifecycle.AnnouncementRepository
import be.mazipro.janaza.api.TooManyRequestsException
import jakarta.servlet.FilterChain
import jakarta.servlet.ReadListener
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.servlet.HandlerExceptionResolver
import tools.jackson.core.JacksonException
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
 * Chooses the global bucket of a report request from the first bytes of its body (S4, P9; M2-18 and M2-19 spec, section
 * 10.3): [ReportBucket.ANNOUNCEMENT] only for a JSON object whose announcementShortId, at its first level, names a
 * published, live announcement, found by the unique index of the short ids. Anything else, an unknown or invented short
 * id included, goes to [ReportBucket.OTHER]: a script that sends well-formed ids does not empty the bucket of the
 * families. Nothing is logged, and the body is never kept.
 */
@Component
class ReportBuckets(
    private val jsonMapper: JsonMapper,
    private val announcements: AnnouncementRepository,
    private val clock: Clock,
) {
    fun classify(
        contentType: String?,
        body: ByteArray,
    ): ReportBucket {
        val shortId = shortId(contentType, body) ?: return ReportBucket.OTHER
        return if (announcements.isLive(shortId, clock.instant())) ReportBucket.ANNOUNCEMENT else ReportBucket.OTHER
    }

    /** The well-formed announcementShortId of a JSON object body, or null. */
    private fun shortId(
        contentType: String?,
        body: ByteArray,
    ): String? {
        val node =
            try {
                body.takeIf { isJson(contentType) }?.let(jsonMapper::readTree)
            } catch (_: JacksonException) {
                null
            }
        return node
            ?.takeIf { it.isObject }
            ?.get("announcementShortId")
            ?.takeIf { it.isString }
            ?.asString()
            ?.takeIf { SHORT_ID.matches(it) }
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
        val bucket = if (declaredTooLarge || prefix.size > limit) ReportBucket.OTHER else buckets.classify(request.contentType, prefix)
        try {
            rateLimiter.acquireGlobal(bucket)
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
