package logre.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import logre.app.R

/** What is red and what is yellow is in docs/design.md. */
internal enum class MessageKind { RED, YELLOW, NEWS }

/** Buttons in a yellow one need `isOnColour`. */
@Composable
internal fun Message(
    kind: MessageKind,
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val isYellow = kind == MessageKind.YELLOW
    Surface(
        modifier.fillMaxWidth(),
        LogreTheme.corners.card,
        if (isYellow) LogreTheme.meanings.warningContainer else colors.surfaceContainerLow,
        if (isYellow) LogreTheme.meanings.onWarningContainer else colors.onSurface,
        border =
            when (kind) {
                MessageKind.RED -> BorderStroke(3.dp, colors.error)
                MessageKind.YELLOW -> null
                MessageKind.NEWS -> BorderStroke(1.dp, colors.outlineVariant)
            },
    ) {
        Column(
            Modifier.padding(horizontal = LogreTheme.spacing.l, vertical = LogreTheme.spacing.m),
            verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s),
        ) {
            val icon =
                when (kind) {
                    MessageKind.RED -> R.drawable.ic_error
                    MessageKind.YELLOW -> R.drawable.ic_warning
                    MessageKind.NEWS -> R.drawable.ic_info
                }
            WithSign(icon, title, isRed = kind == MessageKind.RED)
            content()
        }
    }
}

@Composable
private fun WithSign(
    icon: Int,
    title: String,
    isRed: Boolean,
) = Row(horizontalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s)) {
    val style = MaterialTheme.typography.titleSmall
    val color = if (isRed) MaterialTheme.colorScheme.error else LocalContentColor.current
    Sign(icon, tint = color, style = style)
    Text(title, color = color, style = style)
}

/** Whether the phone knows what the others have logged. */
internal enum class StatusKind(
    val icon: Int,
) {
    UP_TO_DATE(R.drawable.ic_cloud_done),
    CHECKING(R.drawable.ic_sync),
    NOT_SENT(R.drawable.ic_cloud_upload),
    NOT_UP_TO_DATE(R.drawable.ic_cloud_off),
}

internal data class Status(
    val kind: StatusKind,
    val title: String?,
    val text: String,
)

/** Keeps the height of the highest title and the highest text in [all], which has the real names and longest times. */
@Composable
internal fun StatusLine(
    shown: Status,
    all: List<Status>,
    modifier: Modifier = Modifier,
    hasLogresDog: Boolean = false,
) {
    val isOld = shown.kind == StatusKind.NOT_UP_TO_DATE
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.fillMaxWidth(),
        color = if (isOld) colors.errorContainer else colors.surface,
        contentColor = if (isOld) colors.onErrorContainer else colors.onSurface,
    ) {
        KeepsHeight(
            alternatives = {
                Column {
                    KeepsHeight({ for (title in all.mapNotNull { it.title }.distinct()) StatusTitle(title) }) {}
                    KeepsHeight({ for (status in all.distinctBy { it.kind to it.text }) StatusHelp(status) }) {}
                }
            },
            Modifier.padding(horizontal = LogreTheme.spacing.l, vertical = LogreTheme.spacing.xs),
            isLimit = hasLogresDog,
        ) {
            StatusText(shown)
            if (hasLogresDog && isRoomForDog()) DogAfter(shown)
        }
    }
}

/** Only in room that nothing else needs, so that the text never wraps because of it. */
@Composable
private fun DogAfter(status: Status) =
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        val measurer = rememberTextMeasurer()
        val title =
            measurer
                .measure(
                    status.title.orEmpty(),
                    MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                ).size.width
        val size = minOf(maxHeight, 48.dp)
        val dog = with(LocalDensity.current) { (LogreTheme.spacing.s + size).roundToPx() }
        if (title + dog <= constraints.maxWidth) LogresDog(Wag.WHEN_OPENED, size)
    }

@Composable
private fun StatusText(status: Status) =
    Column(Modifier.fillMaxWidth()) {
        status.title?.let { StatusTitle(it) }
        StatusHelp(status)
    }

@Composable
private fun StatusTitle(title: String) = Text(title, style = MaterialTheme.typography.titleLarge)

@Composable
private fun StatusHelp(status: Status) {
    val isOld = status.kind == StatusKind.NOT_UP_TO_DATE
    val colors = MaterialTheme.colorScheme
    val quiet = if (isOld) colors.onErrorContainer else colors.onSurfaceVariant
    Row(horizontalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s)) {
        Sign(status.kind.icon, tint = quiet)
        Text(status.text, color = quiet, fontWeight = if (isOld) FontWeight.Bold else null)
    }
}

/** [isRed] only for what docs/design.md says is red. */
internal data class LineMessage(
    val text: String,
    val isRed: Boolean,
)

/** Keeps its height, also with nothing to say. [all] is everything it can say. */
@Composable
internal fun MessageLine(
    shown: LineMessage?,
    all: List<LineMessage>,
    none: String,
    view: String,
    onView: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val isRed = shown?.isRed == true
    val content = @Composable {
        Column {
            HorizontalDivider(color = if (isRed) colors.error else colors.outlineVariant)
            KeepsHeight(
                alternatives = {
                    LineText(null, none, view)
                    for (message in all) LineText(message, none, view)
                },
                contentAlignment = Alignment.CenterStart,
            ) { LineText(shown, none, view) }
        }
    }
    val width = Modifier.fillMaxWidth()
    Surface(modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
        if (shown == null) {
            Surface(width, contentColor = colors.onSurfaceVariant, content = content)
        } else {
            Surface(
                onView,
                width.semantics { role = Role.Button },
                color = colors.surfaceContainerLow,
                contentColor = if (isRed) colors.error else colors.onSurface,
                content = content,
            )
        }
    }
}

@Composable
private fun LineText(
    message: LineMessage?,
    none: String,
    view: String,
) = Row(
    Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .padding(horizontal = LogreTheme.spacing.l, vertical = LogreTheme.spacing.xs),
    horizontalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (message == null) {
        Text(none)
    } else {
        Sign(if (message.isRed) R.drawable.ic_error else R.drawable.ic_info)
        Text(message.text, Modifier.weight(1f), fontWeight = FontWeight.Bold)
        Text(view, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
    }
}

/** At the bottom of the screen, where it moves nothing when it comes. */
@Composable
internal fun NotSavedLine(
    text: String,
    modifier: Modifier = Modifier,
    end: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier.fillMaxWidth(), color = colors.errorContainer, contentColor = colors.onErrorContainer) {
        Row(
            Modifier
                .navigationBarsPadding()
                .heightIn(min = 48.dp)
                .padding(start = LogreTheme.spacing.l, end = LogreTheme.spacing.s)
                .padding(vertical = LogreTheme.spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f), Arrangement.spacedBy(LogreTheme.spacing.s)) {
                Sign(R.drawable.ic_error)
                Text(text)
            }
            end()
        }
    }
}
