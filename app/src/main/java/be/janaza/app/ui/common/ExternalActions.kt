package be.janaza.app.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import be.janaza.app.R
import be.janaza.app.domain.PhoneNumbers

/** Ouvre les autres apps du téléphone. La personne confirme toujours elle-même l'appel, l'envoi ou le trajet. */
class ExternalActions(
    private val context: Context,
    private val onProblem: (String) -> Unit,
) {
    /** Compose le numéro sans appeler : aucune permission, et pas d'appel par erreur. */
    fun dial(number: String) {
        if (!start(Intent(Intent.ACTION_DIAL, "tel:$number".toUri()))) {
            onProblem(context.getString(R.string.error_no_dialer, PhoneNumbers.format(number)))
        }
    }

    /** Cherche un lieu ou une adresse sur la carte, ou sur le web sans app de carte. */
    fun search(place: String) {
        val query = Uri.encode(place)
        if (!start(Intent(Intent.ACTION_VIEW, "geo:0,0?q=$query".toUri()))) {
            web("https://www.google.com/maps/search/?api=1&query=$query")
        }
    }

    fun web(url: String) = startOrExplain(Intent(Intent.ACTION_VIEW, url.toUri()))

    fun email(address: String) = startOrExplain(Intent(Intent.ACTION_SENDTO, "mailto:$address".toUri()))

    fun share(text: String) {
        val send =
            Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, text)
        startOrExplain(Intent.createChooser(send, context.getString(R.string.share_chooser)))
    }

    private fun startOrExplain(intent: Intent) {
        if (!start(intent)) onProblem(context.getString(R.string.error_no_app))
    }

    private fun start(intent: Intent): Boolean =
        try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
}
