package be.janaza.app.ui.common

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import be.janaza.app.R
import be.janaza.app.domain.PhoneNumbers
import be.janaza.app.domain.model.BurialPlan
import be.janaza.app.domain.model.ContactCategory
import be.janaza.app.domain.model.DeathPlace
import be.janaza.app.domain.model.GuideAction
import be.janaza.app.domain.model.NearbyPlace
import be.janaza.app.domain.model.Phase
import be.janaza.app.domain.model.Region
import be.janaza.app.domain.model.ThemeMode

@get:StringRes
val DeathPlace.label: Int
    get() =
        when (this) {
            DeathPlace.HOME -> R.string.place_home
            DeathPlace.HOSPITAL -> R.string.place_hospital
            DeathPlace.CARE_HOME -> R.string.place_care_home
        }

@get:StringRes
val DeathPlace.note: Int
    get() =
        when (this) {
            DeathPlace.HOME -> R.string.place_home_note
            DeathPlace.HOSPITAL -> R.string.place_hospital_note
            DeathPlace.CARE_HOME -> R.string.place_care_home_note
        }

@get:StringRes
val Region.label: Int
    get() =
        when (this) {
            Region.BRUSSELS -> R.string.region_brussels
            Region.FLANDERS -> R.string.region_flanders
            Region.WALLONIA -> R.string.region_wallonia
        }

@get:StringRes
val BurialPlan.label: Int
    get() =
        when (this) {
            BurialPlan.BELGIUM -> R.string.burial_belgium
            BurialPlan.MOROCCO -> R.string.burial_morocco
            BurialPlan.TURKEY -> R.string.burial_turkey
            BurialPlan.OTHER_COUNTRY -> R.string.burial_other
            BurialPlan.UNDECIDED -> R.string.burial_undecided
        }

@get:StringRes
val BurialPlan.summary: Int
    get() =
        when (this) {
            BurialPlan.BELGIUM -> R.string.situation_belgium
            BurialPlan.MOROCCO -> R.string.situation_morocco
            BurialPlan.TURKEY -> R.string.situation_turkey
            BurialPlan.OTHER_COUNTRY -> R.string.situation_other
            BurialPlan.UNDECIDED -> R.string.situation_undecided
        }

@get:StringRes
val Phase.label: Int
    get() =
        when (this) {
            Phase.NOW -> R.string.phase_now
            Phase.FIRST_DAY -> R.string.phase_first_day
            Phase.BEFORE_BURIAL -> R.string.phase_before_burial
            Phase.AFTER -> R.string.phase_after
        }

@get:StringRes
val ContactCategory.label: Int
    get() =
        when (this) {
            ContactCategory.EMERGENCY -> R.string.category_emergency
            ContactCategory.CONSULATE -> R.string.category_consulate
            ContactCategory.CEMETERY -> R.string.category_cemetery
            ContactCategory.SUPPORT -> R.string.category_support
        }

@get:StringRes
val ThemeMode.label: Int
    get() =
        when (this) {
            ThemeMode.SYSTEM -> R.string.theme_system
            ThemeMode.LIGHT -> R.string.theme_light
            ThemeMode.DARK -> R.string.theme_dark
        }

/** Mots cherchés sur la carte du téléphone. */
@get:StringRes
val NearbyPlace.query: Int
    get() =
        when (this) {
            NearbyPlace.FUNERAL_HOME -> R.string.query_funeral_home
            NearbyPlace.MOSQUE -> R.string.query_mosque
            NearbyPlace.TOWN_HALL -> R.string.query_town_hall
            NearbyPlace.CONSULATE -> R.string.query_consulate
        }

@get:StringRes
private val NearbyPlace.actionLabel: Int
    get() =
        when (this) {
            NearbyPlace.FUNERAL_HOME -> R.string.action_find_funeral_home
            NearbyPlace.MOSQUE -> R.string.action_find_mosque
            NearbyPlace.TOWN_HALL -> R.string.action_find_town_hall
            NearbyPlace.CONSULATE -> R.string.action_find_consulate
        }

@Composable
fun GuideAction.label(): String =
    when (this) {
        is GuideAction.Call -> stringResource(R.string.action_call, contact.name.text(), PhoneNumbers.format(number))
        is GuideAction.Nearby -> stringResource(place.actionLabel)
        is GuideAction.OpenWebsite -> stringResource(R.string.action_open_site, source.label)
        is GuideAction.OpenContacts ->
            stringResource(
                when (category) {
                    ContactCategory.CEMETERY -> R.string.action_see_cemeteries
                    ContactCategory.CONSULATE -> R.string.action_see_consulates
                    ContactCategory.EMERGENCY, ContactCategory.SUPPORT -> R.string.action_see_contacts
                },
            )
        GuideAction.ChangeSituation -> stringResource(R.string.action_choose_destination)
    }

@get:DrawableRes
val GuideAction.icon: Int
    get() =
        when (this) {
            is GuideAction.Call -> R.drawable.ic_call
            is GuideAction.Nearby -> R.drawable.ic_location_on
            is GuideAction.OpenWebsite -> R.drawable.ic_open_in_new
            is GuideAction.OpenContacts -> R.drawable.ic_contacts
            GuideAction.ChangeSituation -> R.drawable.ic_edit
        }
