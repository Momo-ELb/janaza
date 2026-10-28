// Fixture of infra/ci/check-fictitious-names.sh --self-test: the checker must report every line that holds the
// unmarked test name, and no other line. Never compiled.
package be.mazipro.janaza.fixture

class AnnouncementFixtures(private val runId: String, private val named: Boolean, private val input: String?) {
    val named = NewAnnouncement(deceasedDisplay = "Sans Marqueur", commune = "Molenbeek-Saint-Jean")
    val expectedDeceasedName: String = "Sans Marqueur"
    val nullable: String? = null; val deceasedName: String? = "Sans Marqueur"
    val perRun = NewAnnouncement(deceasedDisplay = "$runId Sans Marqueur")
    val repeated = NewAnnouncement(deceasedDisplay = "Sans Marqueur ".repeat(20))
    val lowercase = NewAnnouncement(deceasedDisplay = "fictif Sans Marqueur")
    val glued = NewAnnouncement(deceasedDisplay = "FictifSans Marqueur")
    val body = mapOf("deceasedDisplay" to "Sans Marqueur", "commune" to "21015")
    val raw = "{\"deceasedDisplay\":\"Sans Marqueur\",\"commune\":\"Evere\"}"
    val wrapped = DeceasedDisplay.of("Sans Marqueur")
    val constructed = DeceasedDisplay("Sans Marqueur")
    val json = """
        {
          "deceasedDisplay": "Sans Marqueur",
          "commune": "Forest"
        }
    """
    val conditional = NewAnnouncement(deceasedDisplay = if (named) "Sans Marqueur" else null)
    val otherwise = NewAnnouncement(deceasedDisplay = if (named) null else "Sans Marqueur")
    val elvis = NewAnnouncement(deceasedDisplay = input ?: "Sans Marqueur")
    val deceasedDisplayName: String? = if (named) {
        "Sans Marqueur"
    } else {
        null
    }
    val branches = NewAnnouncement(
        deceasedDisplay = when (runId.length) {
            0 -> null
            else -> "Sans Marqueur"
        },
    )

    fun assertions() {
        node.put("deceased_display", "Sans Marqueur")
        builder.deceasedDisplay("Sans Marqueur")
        assertThat(response.deceasedDisplay).isEqualTo("Sans Marqueur")
        assertThat(response.deceasedDisplay).describedAs("C2: the name given").isEqualTo("Sans Marqueur")
        assertThat(response.deceasedDisplay).isNotNull().isEqualTo("Sans Marqueur")
        assertThat(body["deceasedDisplay"]).isEqualTo("Sans Marqueur")
        assertThat(response.deceasedDisplay, equalTo("Sans Marqueur"))
        assertThat(response).hasFieldOrPropertyWithValue("deceasedDisplay", "Sans Marqueur")
        assertThat(response).extracting("deceasedDisplay").isEqualTo("Sans Marqueur")
        assertThat(body).containsEntry("deceased_display", "Sans Marqueur")
        assertThat("Sans Marqueur").isEqualTo(response.deceasedDisplay)
        assertEquals("Sans Marqueur", response?.deceasedDisplay)
        assertEquals(response.deceasedDisplay, "Sans Marqueur")
        response.deceasedDisplay shouldBe "Sans Marqueur"
        "Sans Marqueur" shouldBe response.deceasedDisplay
        body["deceased_display"] = "Sans Marqueur"
        mockMvc.get("/api/v1/announcements/$id").andExpect {
            jsonPath("$.deceasedDisplay") { value("Sans Marqueur") }
            jsonPath("$.data[0].deceasedDisplay", equalTo("Sans Marqueur"))
        }
        jsonPath("$.deceasedDisplay").value("Sans Marqueur")
        dsl.insertInto(ANNOUNCEMENT).set(ANNOUNCEMENT.DECEASED_DISPLAY, "Sans Marqueur").execute()
        jdbc.update("UPDATE announcement SET deceased_display = 'Sans Marqueur' WHERE id = ?", id)
        jdbc.update("insert into announcement (id, deceased_display) values (?, 'Sans Marqueur')", id)
        assertThat(jdbc.queryForObject("select deceased_display from announcement where id = ?", String::class.java, id))
            .isEqualTo("Sans Marqueur")
        jdbc.execute(
            """
            INSERT INTO announcement (id, commune, deceased_display)
            SELECT uuidv7(), 'Evere', 'Sans Marqueur'
            """,
        )
    }
}
