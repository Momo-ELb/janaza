package be.janaza.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import be.janaza.app.R
import be.janaza.app.ui.theme.LocalHeroColors

enum class ButtonLook { FILLED, SOFT, OUTLINED, HERO, DANGER }

/** Grand bouton pleine largeur, facile à toucher d'une main. Le texte passe à la ligne au lieu d'être coupé. */
@Composable
fun BigButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    look: ButtonLook = ButtonLook.FILLED,
) {
    val colors = MaterialTheme.colorScheme
    val hero = LocalHeroColors.current
    val (container, content) =
        when (look) {
            ButtonLook.FILLED -> colors.primary to colors.onPrimary
            ButtonLook.SOFT -> colors.primaryContainer to colors.onPrimaryContainer
            ButtonLook.OUTLINED -> Color.Transparent to colors.primary
            ButtonLook.HERO -> hero.accent to hero.onAccent
            ButtonLook.DANGER -> Color.Transparent to colors.error
        }
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = 60.dp),
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.buttonColors(containerColor = container, contentColor = content),
        elevation = null,
        border = if (container == Color.Transparent) BorderStroke(2.dp, content) else null,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
        }
        Text(
            text = text,
            modifier = Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.labelLarge,
            // Sur deux lignes, le texte reste collé à son icône.
            textAlign = if (icon == null) TextAlign.Center else TextAlign.Start,
        )
    }
}

/** Choix parmi plusieurs : langue, thème, type de contact. */
@Composable
fun SelectChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier =
            modifier
                .clip(MaterialTheme.shapes.medium)
                .background(if (selected) colors.primary else colors.primaryContainer)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                .heightIn(min = 48.dp)
                .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) colors.onPrimary else colors.onPrimaryContainer,
        )
    }
}

/** Retour, avec l'endroit où l'on se trouve. */
@Composable
fun BackRow(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "",
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(start = 4.dp, end = 20.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
            Icon(
                painterResource(R.drawable.ic_arrow_back),
                contentDescription = stringResource(R.string.back),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
