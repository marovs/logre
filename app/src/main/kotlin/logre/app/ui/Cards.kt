package logre.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import logre.app.R

/** [NEXT] is the next meal, [ASKS] must be answered, and [DONE] steps back. */
internal enum class CardKind { ORDINARY, NEXT, ASKS, DONE }

@Composable
internal fun LogreCard(
    modifier: Modifier = Modifier,
    kind: CardKind = CardKind.ORDINARY,
    contentPadding: PaddingValues =
        PaddingValues(
            start = LogreTheme.spacing.l,
            top = LogreTheme.spacing.m,
            end = LogreTheme.spacing.m,
            bottom = LogreTheme.spacing.m,
        ),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.fillMaxWidth(),
        LogreTheme.corners.card,
        if (kind == CardKind.DONE) colors.surface else colors.surfaceContainerLow,
        colors.onSurface,
        border =
            when (kind) {
                CardKind.ORDINARY, CardKind.DONE -> BorderStroke(1.dp, colors.outlineVariant)
                CardKind.NEXT -> BorderStroke(3.dp, colors.primary)
                CardKind.ASKS -> BorderStroke(3.dp, colors.error)
            },
    ) {
        Column(
            Modifier.padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s),
            content = content,
        )
    }
}

@Composable
internal fun SectionHeading(
    text: String,
    modifier: Modifier = Modifier,
) = Text(
    text,
    modifier.semantics { heading() },
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.titleSmall,
)

/** Between things in a dialog that aren't rows. */
@Composable
internal fun Divider() = HorizontalDivider()

/** One card with a line between each of [rows]. */
@Composable
internal fun RowCard(
    vararg rows: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) = LogreCard(modifier, contentPadding = PaddingValues()) {
    Column {
        rows.forEachIndexed { index, row ->
            if (index > 0) HorizontalDivider(Modifier.padding(start = LogreTheme.spacing.l))
            row()
        }
    }
}

/** As pale as Material makes what is off. */
private const val OFF = 0.38f

/** Opens something when it has [onClick], and then ends with an arrow. */
@Composable
internal fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    text: String? = null,
    value: String? = null,
    isEnabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) = PlainRow(
    title,
    listOfNotNull(text, value.takeIf { isTextLarge() }),
    when {
        onClick == null -> modifier.semantics(mergeDescendants = true) {}
        isEnabled -> modifier.ignoresTapsWhenKeyboardMoves().clickable(role = Role.Button, onClick = onClick)
        else -> modifier.clickable(enabled = false, role = Role.Button, onClick = onClick).alpha(OFF)
    },
) {
    if (value != null && !isTextLarge()) Text(value)
    if (onClick != null) Sign(R.drawable.ic_chevron_right, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun SwitchRow(
    title: String,
    isOn: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    text: String? = null,
) = PlainRow(
    title,
    listOfNotNull(text),
    modifier.ignoresTapsWhenKeyboardMoves().toggleable(isOn, role = Role.Switch, onValueChange = onChange),
) { Switch(isOn, onCheckedChange = null) }

@Composable
private fun PlainRow(
    title: String,
    lines: List<String>,
    modifier: Modifier,
    end: @Composable () -> Unit,
) = Row(
    modifier
        .fillMaxWidth()
        .heightIn(min = 64.dp)
        .padding(start = LogreTheme.spacing.l, end = LogreTheme.spacing.m)
        .padding(vertical = LogreTheme.spacing.s),
    horizontalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        for (line in lines) Text(line, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    end()
}

@Composable
internal fun isTextLarge() = LocalDensity.current.fontScale >= LARGE_TEXT
