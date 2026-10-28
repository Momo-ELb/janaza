package be.mazipro.janaza.api

import jakarta.servlet.FilterChain
import jakarta.servlet.ReadListener
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletRequestWrapper
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.servlet.HandlerExceptionResolver
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * Caps request bodies before anything parses them: a declared Content-Length over [maxBytes] is refused at once,
 * and a body without one (chunked) is read up to [maxBytes] + 1 bytes only. The refusal is a 413 problem detail,
 * rendered by [ApiExceptionHandler] through [exceptionResolver].
 */
class RequestBodyLimitFilter(
    private val maxBytes: Int,
    private val exceptionResolver: HandlerExceptionResolver,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val body = if (request.contentLengthLong > maxBytes) null else request.inputStream.readNBytes(maxBytes + 1)
        if (body == null || body.size > maxBytes) {
            exceptionResolver.resolveException(request, response, null, ContentTooLargeException(maxBytes))
            return
        }
        filterChain.doFilter(BufferedBodyRequest(request, body), response)
    }

    /** The request with its body already read into memory. */
    private class BufferedBodyRequest(
        request: HttpServletRequest,
        private val body: ByteArray,
    ) : HttpServletRequestWrapper(request) {
        override fun getContentLength(): Int = body.size

        override fun getContentLengthLong(): Long = body.size.toLong()

        override fun getInputStream(): ServletInputStream {
            val stream = ByteArrayInputStream(body)
            return object : ServletInputStream() {
                override fun read(): Int = stream.read()

                override fun read(
                    buffer: ByteArray,
                    offset: Int,
                    length: Int,
                ): Int = stream.read(buffer, offset, length)

                override fun isFinished(): Boolean = stream.available() == 0

                override fun isReady(): Boolean = true

                override fun setReadListener(listener: ReadListener) = throw UnsupportedOperationException("blocking reads only")
            }
        }

        override fun getReader(): BufferedReader {
            val charset = characterEncoding?.let(Charset::forName) ?: StandardCharsets.UTF_8
            return BufferedReader(InputStreamReader(getInputStream(), charset))
        }
    }
}
