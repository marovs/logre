package logre.app.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.DialogProperties

/** What is in it scrolls, and the buttons stay. [confirm] and [dismiss] hold a [DialogButton] each. */
@Composable
internal fun LogreDialog(
    title: String,
    onClose: () -> Unit,
    confirm: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismiss: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
    scroll: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) = AlertDialog(
    onDismissRequest = onClose,
    modifier = modifier,
    title = { Text(title, Modifier.semantics { heading() }) },
    text = {
        Column(
            Modifier.verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s),
            content = content,
        )
    },
    confirmButton = confirm,
    dismissButton = dismiss,
    textContentColor = MaterialTheme.colorScheme.onSurface,
    properties = properties,
)

@Composable
internal fun DialogButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.TEXT,
    isEnabled: Boolean = true,
) = LogreButton(text, onClick, modifier, kind, isEnabled = isEnabled)

/** Rises from the bottom, such as the one for *Toilet*. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BottomSheet(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) = ModalBottomSheet(
    onDismissRequest = onClose,
    sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
) {
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = LogreTheme.spacing.l)
            .padding(bottom = LogreTheme.spacing.l)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.m),
    ) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        content()
    }
}

/** Opens at what it stands beside, such as *Eaten?*. */
@Composable
internal fun SmallMenu(
    isOpen: Boolean,
    options: List<Pair<String, () -> Unit>>,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) = DropdownMenu(isOpen, onClose, modifier) {
    for ((text, onChoose) in options) {
        DropdownMenuItem(
            text = { Text(text, style = MaterialTheme.typography.bodyLarge) },
            onClick = {
                onClose()
                onChoose()
            },
        )
    }
}
