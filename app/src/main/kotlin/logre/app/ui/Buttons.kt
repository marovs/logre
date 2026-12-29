package logre.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import logre.app.R

/** When to use which is in docs/design.md. */
internal enum class ButtonKind { FILLED, TONAL, OUTLINED, TEXT, REMOVING }

/**
 * [isLarge] is for the main button of a page. [isSaving] turns it off and shows that something happens. [isOnColour] is
 * for a red or yellow field, where blue can't be read.
 */
@Composable
internal fun LogreButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.OUTLINED,
    isLarge: Boolean = false,
    isEnabled: Boolean = true,
    isSaving: Boolean = false,
    isOnColour: Boolean = false,
) {
    val isOn = isEnabled && !isSaving
    val sized = modifier.ignoresTapsWhenKeyboardMoves().heightIn(min = if (isLarge) 56.dp else 48.dp)
    val shape = LogreTheme.corners.button
    val padding = PaddingValues(horizontal = if (kind == ButtonKind.TEXT) 12.dp else 20.dp, vertical = 8.dp)
    val content: @Composable RowScope.() -> Unit = {
        if (isSaving) {
            SmallLoading(if (isOnColour) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(LogreTheme.spacing.s))
        }
        Text(
            text,
            textAlign = TextAlign.Center,
            style = if (isLarge) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
        )
    }

    @Composable
    fun solid(colors: ButtonColors) =
        Button(onClick, sized, isOn, shape, colors, elevation = null, contentPadding = padding, content = content)

    val scheme = MaterialTheme.colorScheme
    val words = if (isOnColour) LocalContentColor.current else scheme.primary
    when (kind) {
        ButtonKind.FILLED -> solid(ButtonDefaults.buttonColors())
        ButtonKind.TONAL -> solid(ButtonDefaults.filledTonalButtonColors())
        ButtonKind.REMOVING -> solid(ButtonDefaults.buttonColors(scheme.errorContainer, scheme.onErrorContainer))
        ButtonKind.OUTLINED -> {
            val edge = if (isOnColour) words else scheme.outline
            OutlinedButton(
                onClick,
                sized,
                isOn,
                shape,
                ButtonDefaults.outlinedButtonColors(contentColor = words),
                border = BorderStroke(1.5.dp, if (isOn) edge else edge.copy(alpha = 0.38f)),
                contentPadding = padding,
                content = content,
            )
        }
        ButtonKind.TEXT ->
            TextButton(
                onClick,
                sized,
                isOn,
                shape,
                ButtonDefaults.textButtonColors(contentColor = words),
                contentPadding = padding,
                content = content,
            )
    }
}

/** The main button on a card, such as *Given*. Larger than the others, because it is tapped most. */
@Composable
internal fun MainCardButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.OUTLINED,
) = LogreButton(text, onClick, modifier.widthIn(min = 100.dp).heightIn(min = 60.dp), kind, isLarge = true)

/** Side by side when there is room. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ButtonRow(
    modifier: Modifier = Modifier,
    content: @Composable FlowRowScope.() -> Unit,
) = FlowRow(
    modifier,
    horizontalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s),
    verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s),
    content = content,
)

/** Small corrections on a card, such as *Undo*. Holds [CardTextButton]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CardTextButtons(
    modifier: Modifier = Modifier,
    content: @Composable FlowRowScope.() -> Unit,
) = FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(20.dp), content = content)

/** Starts in line with the text above it. */
@Composable
internal fun CardTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) = Box(
    modifier
        .clip(LogreTheme.corners.button)
        .ignoresTapsWhenKeyboardMoves()
        .clickable(role = Role.Button, onClick = onClick)
        .defaultMinSize(48.dp, 48.dp),
    contentAlignment = Alignment.CenterStart,
) { Text(text, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge) }

/**
 * *Undo* takes back what somebody did, and *Restore* brings back what was deleted or undone. It stands on [what]. The
 * other one comes where this one was, so a second tap must not reach it. [change] differs for each time.
 */
@Composable
internal fun UndoButton(
    what: String,
    isRestore: Boolean,
    change: Any,
    onClick: () -> Unit,
) {
    val text = stringResource(if (isRestore) R.string.restore else R.string.undo)
    val said = stringResource(R.string.label_and_value, text, what)
    CardTextButton(
        text,
        onClick,
        Modifier.ignoresTapsForOthers(change to isRestore).semantics { contentDescription = said },
    )
}

/** Such as *Toilet*, with how long ago it was in [status]. */
@Composable
internal fun QuickButton(
    name: String,
    status: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) = Button(
    onClick,
    modifier.ignoresTapsWhenKeyboardMoves().heightIn(min = 56.dp),
    shape = LogreTheme.corners.button,
    colors = ButtonDefaults.filledTonalButtonColors(),
    elevation = null,
    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
) {
    Column(Modifier.weight(1f, fill = false)) {
        Text(name, style = MaterialTheme.typography.labelLarge)
        Text(status, style = MaterialTheme.typography.bodyMedium)
    }
}
