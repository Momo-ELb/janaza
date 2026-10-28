// Fixture of infra/ci/check-fictitious-names.sh --self-test: the checker must report every line that holds the
// unmarked test name, and no other line. Never compiled.
package be.mazipro.janaza.fixture

class AnnouncementFixtures(private val runId: String) {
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
    val json = """
        {
          "deceasedDisplay": "Sans Marqueur",
          "commune": "Forest"
        }
    """

    fun assertions() {
        node.put("deceased_display", "Sans Marqueur")
        builder.deceasedDisplay("Sans Marqueur")
        assertThat(response.deceasedDisplay).isEqualTo("Sans Marqueur")
        assertEquals("Sans Marqueur", response?.deceasedDisplay)
        response.deceasedDisplay shouldBe "Sans Marqueur"
        mockMvc.get("/api/v1/announcements/$id").andExpect {
            jsonPath("$.deceasedDisplay") { value("Sans Marqueur") }
            jsonPath("$.data[0].deceasedDisplay", equalTo("Sans Marqueur"))
        }
        jsonPath("$.deceasedDisplay").value("Sans Marqueur")
        jdbc.update("UPDATE announcement SET deceased_display = 'Sans Marqueur' WHERE id = ?", id)
        jdbc.update("insert into announcement (id, deceased_display) values (?, 'Sans Marqueur')", id)
    }
}
