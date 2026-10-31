package be.mazipro.janaza.content

/**
 * The communes of the `commune` table (V2__create_commune.sql, V8__add_communes_hosting_brussels_cemeteries.sql), by
 * REFNIS code, with their region: validateContent runs without a database (rule `commune`). KnownCommunesTests checks
 * that both stay equal; a migration that adds communes adds them here too.
 */
object KnownCommunes {
    val regions: Map<String, Region> =
        listOf(
            "21001", // Anderlecht
            "21002", // Auderghem
            "21003", // Berchem-Sainte-Agathe
            "21004", // Bruxelles
            "21005", // Etterbeek
            "21006", // Evere
            "21007", // Forest
            "21008", // Ganshoren
            "21009", // Ixelles
            "21010", // Jette
            "21011", // Koekelberg
            "21012", // Molenbeek-Saint-Jean
            "21013", // Saint-Gilles
            "21014", // Saint-Josse-ten-Noode
            "21015", // Schaerbeek
            "21016", // Uccle
            "21017", // Watermael-Boitsfort
            "21018", // Woluwe-Saint-Lambert
            "21019", // Woluwe-Saint-Pierre
        ).associateWith { Region.BRUSSELS } +
            // V8: outside the Region, where a Brussels commune manages a cemetery (directory only, no subscription zone).
            listOf(
                "23003", // Beersel: Forest's cemetery, in Alsemberg
                "23103", // Wezembeek-Oppem: Etterbeek's cemetery
            ).associateWith { Region.FLANDERS }
}
