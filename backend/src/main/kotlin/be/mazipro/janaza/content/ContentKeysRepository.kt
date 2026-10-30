package be.mazipro.janaza.content

import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.util.UUID

/** The keys that the call targets of the content name (S9): active organizations imported from content/, and cemeteries. */
@Repository
class ContentKeysRepository(
    private val jdbc: JdbcClient,
) {
    fun activeKeys(): ActiveContentKeys =
        ActiveContentKeys(
            organizationIds =
                jdbc
                    .sql("SELECT content_key, id FROM organization WHERE content_key IS NOT NULL AND withdrawn_at IS NULL")
                    .query { rs, _ -> rs.getString("content_key") to rs.getObject("id", UUID::class.java) }
                    .list()
                    .toMap(),
            cemeteryKeys =
                jdbc
                    .sql("SELECT key FROM cemetery WHERE withdrawn_at IS NULL")
                    .query { rs, _ -> rs.getString("key") }
                    .list()
                    .toSet(),
        )
}
