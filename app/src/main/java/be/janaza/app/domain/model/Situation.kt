package be.janaza.app.domain.model

enum class DeathPlace { HOME, HOSPITAL, CARE_HOME }

enum class Region { BRUSSELS, FLANDERS, WALLONIA }

enum class BurialPlan { BELGIUM, MOROCCO, TURKEY, OTHER_COUNTRY, UNDECIDED }

/** Les trois réponses de départ. Rien n'identifie la personne décédée ni la famille. */
data class Situation(
    val place: DeathPlace,
    val region: Region,
    val burial: BurialPlan,
)

/** Un ensemble vide veut dire « dans tous les cas ». */
data class Condition(
    val places: Set<DeathPlace> = emptySet(),
    val regions: Set<Region> = emptySet(),
    val burials: Set<BurialPlan> = emptySet(),
) {
    fun matches(situation: Situation): Boolean =
        (places.isEmpty() || situation.place in places) &&
            (regions.isEmpty() || situation.region in regions) &&
            (burials.isEmpty() || situation.burial in burials)
}
