package be.mazipro.janaza.reference

import be.mazipro.janaza.PostgisIntegrationTest
import org.hamcrest.Matchers.everyItem
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import kotlin.test.assertEquals

/** GET /api/v1/communes (M2-13 spec, section 4): a short reference list, not paginated. */
class CommuneApiTests
    @Autowired
    constructor(
        private val mockMvc: MockMvc,
        private val repository: CommuneRepository,
    ) : PostgisIntegrationTest() {
        @Test
        fun `M2-13 B5 lists the 19 communes of Brussels by French name`() {
            mockMvc.get("/api/v1/communes?region=BRUSSELS").andExpect {
                status { isOk() }
                jsonPath("$.data.length()") { value(19) }
                jsonPath("$.data[0].nisCode") { value("21001") }
                jsonPath("$.data[0].nameFr") { value("Anderlecht") }
                jsonPath("$.data[0].nameNl") { value("Anderlecht") }
                jsonPath("$.data[0].region") { value("BRUSSELS") }
                jsonPath("$.data[18].nameFr") { value("Woluwe-Saint-Pierre") }
                jsonPath("$.data[*].region") { value(everyItem(org.hamcrest.Matchers.equalTo("BRUSSELS"))) }
                jsonPath("$.pagination") { doesNotExist() }
            }
            val names = repository.findCommunes(null).map { it.nameFr }
            assertEquals(names.sorted(), names)
            mockMvc.get("/api/v1/communes").andExpect { jsonPath("$.data.length()") { value(19) } }
        }

        @Test
        fun `M2-13 answers an empty list for a region without commune, 400 for an unknown region`() {
            mockMvc.get("/api/v1/communes?region=FLANDERS").andExpect {
                status { isOk() }
                jsonPath("$.data.length()") { value(0) }
            }
            mockMvc.get("/api/v1/communes?region=BXL").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].parameter") { value("region") }
                jsonPath("$.errors[0].message") { value("must be one of BRUSSELS, FLANDERS, WALLONIA") }
            }
        }

        @Test
        fun `M2-13 N4 revalidates the list with its ETag`() {
            val etag =
                mockMvc
                    .get("/api/v1/communes")
                    .andExpect { header { string(HttpHeaders.CACHE_CONTROL, "no-cache") } }
                    .andReturn()
                    .response
                    .getHeader(HttpHeaders.ETAG)

            mockMvc.get("/api/v1/communes") { header(HttpHeaders.IF_NONE_MATCH, checkNotNull(etag)) }.andExpect {
                status { isNotModified() }
                content { string("") }
            }
        }
    }
