package logre.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import logre.app.R

/** Beside text. Grows with it, and stays by its first line. The words say the same, so TalkBack skips it. */
@Composable
internal fun Sign(
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    val (letters, size) = with(LocalDensity.current) { style.fontSize.toDp() to 20.sp.toDp() }
    // Android enlarges small text more than large, and the line follows the letters.
    val line = letters * (style.lineHeight.value / style.fontSize.value)
    Box(modifier.height(line), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(size), tint)
    }
}

/** The large check mark on a meal that is given. The words say the same, so TalkBack skips it. */
@Composable
internal fun GivenMark(modifier: Modifier = Modifier) =
    Icon(painterResource(R.drawable.ic_check_circle), null, modifier.size(40.dp), LogreTheme.meanings.given)

@Composable
internal fun LogreIconButton(
    @DrawableRes icon: Int,
    words: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) = IconButton(onClick, modifier.ignoresTapsWhenKeyboardMoves()) { Icon(painterResource(icon), words) }

internal enum class LabelKind { GIVEN, NOT_LOGGED, SKIPPED }

/** Says how something stands. */
@Composable
internal fun StateLabel(
    kind: LabelKind,
    text: String,
    modifier: Modifier = Modifier,
) {
    val meanings = LogreTheme.meanings
    val colors = MaterialTheme.colorScheme
    val (icon, field, words) =
        when (kind) {
            LabelKind.GIVEN -> Triple(R.drawable.ic_check_circle, meanings.givenContainer, meanings.onGivenContainer)
            LabelKind.NOT_LOGGED ->
                Triple(R.drawable.ic_radio_button_unchecked, meanings.notLogged, meanings.onNotLogged)
            LabelKind.SKIPPED ->
                Triple(R.drawable.ic_do_not_disturb_on, colors.surfaceContainerHighest, colors.onSurface)
        }
    Surface(modifier, LogreTheme.corners.label, field, words) {
        Row(
            Modifier.padding(horizontal = LogreTheme.spacing.s),
            horizontalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s),
        ) {
            Sign(icon)
            Text(text, fontWeight = FontWeight.Bold)
        }
    }
}
