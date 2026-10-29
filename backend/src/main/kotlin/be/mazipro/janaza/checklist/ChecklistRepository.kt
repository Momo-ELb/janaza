package be.mazipro.janaza.checklist

import be.mazipro.janaza.content.Checklist
import be.mazipro.janaza.content.ChecklistRecord
import be.mazipro.janaza.content.ChecklistStatus
import be.mazipro.janaza.content.ContentKind
import be.mazipro.janaza.content.Destination
import be.mazipro.janaza.content.Region
import be.mazipro.janaza.content.toModel
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

/** The checklists that the import stored (V5), withdrawn ones included: the rules of content.rules choose among them. */
@Repository
class ChecklistRepository(
    private val jdbc: JdbcClient,
) {
    private val json = JsonMapper.builder().build()

    /** The checklists of [region], at most one per destination, with their files read back into the model. */
    fun findByRegion(region: Region): List<ChecklistRecord> =
        jdbc
            .sql(
                """
                SELECT region, destination, status, revision, content::text AS content, withdrawn_at
                FROM checklist
                WHERE region = :region
                """,
            ).param("region", region.name)
            .query { rs, _ ->
                ChecklistRecord(
                    region = Region.valueOf(rs.getString("region")),
                    destination = Destination.valueOf(rs.getString("destination")),
                    status = ChecklistStatus.valueOf(rs.getString("status")),
                    revision = rs.getInt("revision"),
                    // The file was valid at its import: its schema has checked every type.
                    content = toModel(ContentKind.CHECKLIST, json.readTree(rs.getString("content"))) as Checklist,
                    withdrawnAt = rs.getObject("withdrawn_at", OffsetDateTime::class.java)?.toInstant(),
                )
            }.list()
}
