package be.mazipro.janaza.content

import be.mazipro.janaza.PostgisIntegrationTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import kotlin.test.assertEquals

/** validateContent knows the communes without a database (rule `commune`): its list is the `commune` table's (M2-11). */
class KnownCommunesTests
    @Autowired
    constructor(
        private val jdbc: JdbcClient,
    ) : PostgisIntegrationTest() {
        @Test
        fun `B1 A5 KnownCommunes equals the commune table`() {
            val table =
                jdbc
                    .sql("SELECT nis_code, region FROM commune")
                    .query { rs, _ -> rs.getString("nis_code") to Region.valueOf(rs.getString("region")) }
                    .list()
                    .toMap()

            assertEquals(table, KnownCommunes.regions)
        }
    }
