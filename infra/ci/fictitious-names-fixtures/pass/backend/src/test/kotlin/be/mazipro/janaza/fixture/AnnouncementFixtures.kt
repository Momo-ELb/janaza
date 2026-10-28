// Fixture of infra/ci/check-fictitious-names.sh --self-test: every deceased name below is acceptable, and the other
// literals on the same lines (communes, consent, gender, messages, field names) are not deceased names. Never compiled.
package be.mazipro.janaza.fixture

import org.junit.jupiter.api.DisplayName

data class NewAnnouncement(
    val deceasedDisplay: String?,
    val deceasedDisplayConsent: Boolean = false,
    val deceasedGender: String = "MALE",
    val commune: String = "Bruxelles",
)

class AnnouncementFixtures(private val runId: String, private val named: Boolean, private val input: String?) {
    val named = NewAnnouncement(deceasedDisplay = "Fictif Testeur", deceasedDisplayConsent = true, commune = "Molenbeek-Saint-Jean")
    val anonymous = NewAnnouncement(deceasedDisplay = null, deceasedGender = "FEMALE", commune = "Anderlecht")
    val perRun = NewAnnouncement(deceasedDisplay = "Fictif $runId", commune = "Ixelles")
    val markerConstant = NewAnnouncement(deceasedDisplay = "$DECEASED_NAME_MARKER$runId")
    val tooLong = NewAnnouncement(deceasedDisplay = "Fictif " + "x".repeat(200))
    val blank = NewAnnouncement(deceasedDisplay = "   ")
    val markerOnly = NewAnnouncement(deceasedDisplay = "Fictif")
    val formula = NewAnnouncement(deceasedDisplay = "Un frère de la communauté")
    val conditional = NewAnnouncement(deceasedDisplay = if (named) "Fictif Conditionnel" else null)
    val elvis = NewAnnouncement(deceasedDisplay = input ?: "une sœur de la communauté")
    val expectedDeceasedName: String = "Fictif Attendu"
    val body = mapOf("deceasedDisplay" to "Fictif Corps", "commune" to "21015")
    val raw = "{\"deceasedDisplay\":\"Fictif Echappé\",\"commune\":\"Evere\"}"
    val json = """
        {"deceasedDisplay": "Fictif Brut", "deceasedDisplayConsent": true, "commune": "Forest"}
    """
    val shown = if (named) input else "un frère de la communauté"

    @Column(name = "deceased_display", length = 120)
    var column: String? = null

    @DisplayName("C5 deceased_display is purged 7 days after the prayer")
    fun `deceasedDisplay is anonymous by default`() {
        assertThat(response.deceasedDisplay).isEqualTo("une sœur de la communauté")
        assertThat(response.deceasedDisplay).describedAs("C5: purged after 7 days").isNull()
        assertEquals("Fictif Testeur", response?.deceasedDisplay)
        if (response.deceasedDisplay == null) error("missing name")
        val shown = response.deceasedDisplay ?: "anonymous"
        mockMvc.get("/api/v1/announcements/$id").andExpect {
            jsonPath("$.deceasedDisplay") { value("Fictif Testeur") }
            jsonPath("$.deceasedDisplay", nullValue())
            jsonPath("$.errors[0].parameter") { value("deceasedDisplay") }
            jsonPath("$.errors[0].detail") { value("must not contain digits") }
        }
        jsonPath("$.deceasedDisplay").doesNotExist()
        jdbc.update("insert into announcement (id, deceased_display, commune) values (?, ?, 'Ixelles')", id, "Fictif Lié")
        jdbc.update("UPDATE announcement SET deceased_display = NULL, purged_at = now() WHERE id = ?", id)
        jdbc.queryForObject("select deceased_display from announcement where commune = 'Ixelles'", String::class.java)
        assertThat(jdbc.queryForObject("select deceased_display from announcement where id = ?", String::class.java, id))
            .isNull()
    }

    @Test
    fun `C2 a name requires the consent and has no digits`() {
        val error = assertThrows<InvalidParameterException> { validator.validate(request) }
        assertThat(error).isEqualTo(InvalidParameterException("deceasedDisplay", "requires consentName = true"))
        assertThat(problem.errors).containsExactly(ParameterError("deceased_display", "must not contain digits"))
        assertThat(problem.errors.single().parameter).isEqualTo("deceasedDisplay")
        assertThat(validator.errorsFor("deceasedDisplay")).contains("must not contain digits")
        assertThat(schema.properties.deceasedDisplay.type).isEqualTo("string")
        assertThat(response.deceasedDisplay?.length).isEqualTo(120)
    }

    companion object {
        const val DECEASED_DISPLAY = "deceased_display"
        const val DECEASED_NAME_MARKER = "Fictif "
    }
}
