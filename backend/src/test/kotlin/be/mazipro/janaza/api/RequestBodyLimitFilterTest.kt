package be.mazipro.janaza.api

import jakarta.servlet.ReadListener
import jakarta.servlet.ServletInputStream
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.web.servlet.HandlerExceptionResolver
import org.springframework.web.servlet.ModelAndView
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class RequestBodyLimitFilterTest {
    private val refusals = mutableListOf<Exception>()
    private val resolver =
        HandlerExceptionResolver { _, _, _, exception ->
            refusals += exception
            ModelAndView()
        }
    private val filter = RequestBodyLimitFilter(maxBytes = 16, exceptionResolver = resolver)
    private val chain = MockFilterChain()

    @Test
    fun `passes a body within the limit on to the application`() {
        val request = MockHttpServletRequest("POST", "/api/v1/reports").apply { setContent("""{"type":"PLACE"}""".toByteArray()) }

        filter.doFilter(request, MockHttpServletResponse(), chain)

        assertTrue(refusals.isEmpty())
        assertEquals(
            """{"type":"PLACE"}""",
            chain.request!!
                .inputStream
                .readAllBytes()
                .decodeToString(),
        )
        assertEquals(16, chain.request!!.contentLength)
    }

    @Test
    fun `refuses a declared length over the limit without reading the body`() {
        val request =
            object : MockHttpServletRequest("POST", "/api/v1/reports") {
                override fun getInputStream(): ServletInputStream = fail("the body must not be read")
            }.apply { setContent(ByteArray(17)) }

        filter.doFilter(request, MockHttpServletResponse(), chain)

        assertIs<ContentTooLargeException>(refusals.single())
        assertNull(chain.request)
    }

    @Test
    fun `stops reading a body without declared length just past the limit`() {
        val endless = EndlessStream()
        val request =
            object : MockHttpServletRequest("POST", "/api/v1/reports") {
                override fun getContentLengthLong(): Long = -1

                override fun getInputStream(): ServletInputStream = endless
            }

        filter.doFilter(request, MockHttpServletResponse(), chain)

        assertIs<ContentTooLargeException>(refusals.single())
        assertEquals(17, endless.bytesRead)
        assertNull(chain.request)
    }

    /** A chunked body that never ends. */
    private class EndlessStream : ServletInputStream() {
        var bytesRead = 0L

        override fun read(): Int {
            bytesRead++
            return 'x'.code
        }

        override fun isFinished(): Boolean = false

        override fun isReady(): Boolean = true

        override fun setReadListener(listener: ReadListener) = throw UnsupportedOperationException()
    }
}
