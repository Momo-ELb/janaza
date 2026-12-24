package be.janaza.app.domain

import be.janaza.app.domain.model.BurialPlan
import be.janaza.app.domain.model.Condition
import be.janaza.app.domain.model.ConditionalText
import be.janaza.app.domain.model.Contact
import be.janaza.app.domain.model.ContactCategory
import be.janaza.app.domain.model.ContactDirectory
import be.janaza.app.domain.model.DeathPlace
import be.janaza.app.domain.model.DocumentKind
import be.janaza.app.domain.model.GuideContent
import be.janaza.app.domain.model.GuideDocument
import be.janaza.app.domain.model.GuideStep
import be.janaza.app.domain.model.LocalizedText
import be.janaza.app.domain.model.NearbyPlace
import be.janaza.app.domain.model.Phase
import be.janaza.app.domain.model.Phone
import be.janaza.app.domain.model.Region
import be.janaza.app.domain.model.Situation
import be.janaza.app.domain.model.Source
import be.janaza.app.domain.model.StepAction
import java.time.LocalDate

fun text(value: String) = LocalizedText(fr = value, nl = "$value (nl)", en = "$value (en)")

val VERIFIED_ON: LocalDate = LocalDate.of(2026, 12, 24)

val HOME_BRUSSELS_BELGIUM = Situation(DeathPlace.HOME, Region.BRUSSELS, BurialPlan.BELGIUM)
val HOSPITAL_FLANDERS_TURKEY = Situation(DeathPlace.HOSPITAL, Region.FLANDERS, BurialPlan.TURKEY)

/** Petit guide fictif : assez pour vérifier les règles sans dépendre du vrai contenu. */
fun sampleContent() =
    GuideContent(
        verifiedOn = VERIFIED_ON,
        sources = listOf(Source("official", "exemple.be", "https://exemple.be")),
        documents =
            listOf(
                GuideDocument("card", DocumentKind.GATHER, text("Carte"), text("Pour la commune")),
                GuideDocument("certificate", DocumentKind.RECEIVE, text("Certificat"), text("Du médecin")),
                GuideDocument("passport", DocumentKind.GATHER, text("Passeport"), text("Pour le consulat")),
            ),
        steps =
            listOf(
                GuideStep(
                    id = "declare",
                    phase = Phase.FIRST_DAY,
                    title = text("Déclarer"),
                    summary = text("À la commune"),
                    howTo =
                        listOf(
                            ConditionalText(text("Allez à la commune"), Condition(regions = setOf(Region.BRUSSELS))),
                            ConditionalText(text("Tout est en ligne"), Condition(regions = setOf(Region.FLANDERS))),
                        ),
                    documentIds = listOf("card", "certificate"),
                    actions = listOf(StepAction.Nearby(NearbyPlace.TOWN_HALL), StepAction.OpenSource("official")),
                    goodToKnow = listOf(ConditionalText(text("Deux adultes"), Condition(regions = setOf(Region.BRUSSELS)))),
                    sourceIds = listOf("official"),
                ),
                GuideStep(
                    id = "doctor",
                    phase = Phase.NOW,
                    title = text("Appeler un médecin"),
                    summary = text("Il constate le décès"),
                    howTo = listOf(ConditionalText(text("Appelez"))),
                    condition = Condition(places = setOf(DeathPlace.HOME)),
                    documentIds = listOf("certificate"),
                    actions = listOf(StepAction.Call("doctor-on-duty"), StepAction.Call("unknown")),
                    sourceIds = listOf("official"),
                ),
                GuideStep(
                    id = "consulate",
                    phase = Phase.FIRST_DAY,
                    title = text("Consulat"),
                    summary = text("Demander l'accord"),
                    howTo = listOf(ConditionalText(text("Appelez le consulat"))),
                    condition = Condition(burials = setOf(BurialPlan.TURKEY)),
                    documentIds = listOf("passport", "card"),
                    actions = listOf(StepAction.OpenContacts(ContactCategory.CONSULATE, "TR"), StepAction.ChangeSituation),
                    practicalAdvice = true,
                ),
            ),
    )

fun sampleDirectory() =
    ContactDirectory(
        verifiedOn = VERIFIED_ON,
        contacts =
            listOf(
                Contact(
                    id = "doctor-on-duty",
                    category = ContactCategory.EMERGENCY,
                    name = text("Médecin de garde"),
                    phones = listOf(Phone("1733")),
                    confirmed = true,
                ),
                Contact(
                    id = "consulate-antwerp",
                    category = ContactCategory.CONSULATE,
                    name = text("Consulat fictif, Anvers"),
                    city = "Wilrijk",
                    regions = setOf(Region.FLANDERS),
                    country = "TR",
                    phones = listOf(Phone("+3230000000")),
                ),
                Contact(
                    id = "consulate-liege",
                    category = ContactCategory.CONSULATE,
                    name = text("Consulat fictif, Liège"),
                    city = "Liège",
                    regions = setOf(Region.WALLONIA),
                    country = "MA",
                    address = "Rue de l'Exemple 1, 4000 Liège",
                ),
                Contact(
                    id = "cemetery-brussels",
                    category = ContactCategory.CEMETERY,
                    name = text("Cimetière fictif"),
                    city = "Evere",
                    regions = setOf(Region.BRUSSELS),
                ),
            ),
    )
