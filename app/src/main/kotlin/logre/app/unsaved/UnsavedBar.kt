package logre.app.unsaved

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.data.Unsaved
import logre.app.ui.ButtonKind
import logre.app.ui.ButtonRow
import logre.app.ui.DialogButton
import logre.app.ui.Divider
import logre.app.ui.LogreButton
import logre.app.ui.LogreDialog
import logre.app.ui.LogreTheme
import logre.app.ui.NotSavedLine
import logre.app.ui.SectionHeading
import logre.app.ui.Small
import logre.app.ui.day
import logre.app.ui.ignoresTapsForOthers
import logre.app.ui.time
import logre.domain.unsaved.ToldLog
import logre.domain.unsaved.UnknownLog
import java.time.ZonedDateTime

/** At the bottom, where it moves nothing when it comes. */
@Composable
internal fun UnsavedBar(
    unsaved: Unsaved,
    onTryAgain: (String) -> Unit,
    onForget: (String) -> Unit,
) {
    val logs = unsaved.logs
    if (unsaved == Unsaved()) return
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val only = logs.singleOrNull()
    val hasUnknown = unsaved.unknown.isNotEmpty()
    val known =
        when {
            unsaved.isUnreadable -> stringResource(R.string.unsaved_unreadable)
            only?.reason == ToldLog.Reason.SENT_AGAIN -> stringResource(R.string.sending_again, whatWas(only.log))
            only != null -> stringResource(R.string.not_saved_one, whatWas(only.log))
            logs.isNotEmpty() -> pluralStringResource(R.plurals.not_saved_count, logs.size, logs.size)
            else -> null
        }
    val other =
        if (hasUnknown) {
            stringResource(if (known == null) R.string.unsaved_unknown else R.string.unsaved_unknown_too)
        } else {
            null
        }
    NotSavedLine(listOfNotNull(known, other).joinToString("\n")) {
        if (logs.isNotEmpty() || hasUnknown) {
            LogreButton(
                stringResource(R.string.see),
                onClick = { isOpen = true },
                kind = ButtonKind.TEXT,
                isOnColour = true,
            )
        }
    }
    if (isOpen && (logs.isNotEmpty() || hasUnknown)) UnsavedDialog(unsaved, onTryAgain, onForget) { isOpen = false }
}

/** When one log goes away, the next one comes where it was, and a second tap must not remove that too. */
@Composable
internal fun UnsavedDialog(
    unsaved: Unsaved,
    onTryAgain: (String) -> Unit,
    onForget: (String) -> Unit,
    onClose: () -> Unit,
) = LogreDialog(
    stringResource(if (unsaved.logs.isEmpty()) R.string.unknown_title else R.string.not_saved_title),
    onClose,
    confirm = { DialogButton(stringResource(R.string.close), onClose) },
) {
    Column(Modifier.ignoresTapsForOthers(unsaved), Arrangement.spacedBy(LogreTheme.spacing.s)) {
        val logs = unsaved.logs
        if (logs.isNotEmpty()) Text(stringResource(R.string.not_saved_help))
        if (logs.any { it.reason == ToldLog.Reason.LOST }) Text(stringResource(R.string.try_again_help))
        for (told in logs) {
            key(told.log.id) {
                Divider()
                Unsaved(told, { onTryAgain(told.log.id) }, { onForget(told.log.id) })
            }
        }
        for ((index, log) in unsaved.unknown.withIndex()) {
            key(log.id) {
                Divider()
                if (index == 0 && logs.isNotEmpty()) SectionHeading(stringResource(R.string.unknown_title))
                Unknown(log) { onForget(log.id) }
            }
        }
    }
}

@Composable
private fun Unsaved(
    told: ToldLog,
    onTryAgain: () -> Unit,
    onForget: () -> Unit,
) {
    val log = told.log
    Column(verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.xs)) {
        Text(whatWas(log), style = MaterialTheme.typography.titleMedium)
        LoggedOn(log.at.atZone(log.householdZone))
        when (told.reason) {
            ToldLog.Reason.LOST -> Unit
            ToldLog.Reason.SENT_AGAIN -> Text(stringResource(R.string.is_sent_again))
            ToldLog.Reason.OVERTAKEN -> Text(stringResource(R.string.not_saved_overtaken))
            ToldLog.Reason.REMOVED -> Text(stringResource(R.string.not_saved_removed))
            ToldLog.Reason.SIGNED_OUT -> Text(stringResource(R.string.not_saved_signed_out))
        }
        ButtonRow {
            if (told.reason == ToldLog.Reason.LOST) LogreButton(stringResource(R.string.try_again), onTryAgain)
            if (told.reason != ToldLog.Reason.SENT_AGAIN) {
                LogreButton(stringResource(R.string.remove_from_list), onForget, kind = ButtonKind.TEXT)
            }
        }
    }
}

@Composable
private fun Unknown(
    log: UnknownLog,
    onForget: () -> Unit,
) = Column(verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.xs)) {
    val change = stringResource(if (log.at == null) R.string.unknown_log else R.string.a_change)
    val title = log.dogName?.let { stringResource(R.string.label_and_value, it, change) } ?: change
    Text(title, style = MaterialTheme.typography.titleMedium)
    log.at?.let { LoggedOn(it) }
    Text(stringResource(R.string.unknown_help))
    ButtonRow { LogreButton(stringResource(R.string.remove_from_list), onForget, kind = ButtonKind.TEXT) }
}

@Composable
private fun LoggedOn(at: ZonedDateTime) =
    Small(stringResource(R.string.logged_on, day(at.toLocalDate()), time(at.toLocalTime())))
