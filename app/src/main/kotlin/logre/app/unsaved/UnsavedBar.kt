package logre.app.unsaved

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import logre.app.R
import logre.app.data.Unsaved
import logre.app.today.Small
import logre.app.ui.day
import logre.app.ui.time
import logre.domain.unsaved.ToldLog

/** At the bottom, where it moves nothing when it comes. */
@Composable
internal fun UnsavedBar(
    unsaved: Unsaved,
    onTryAgain: (String) -> Unit,
    onForget: (String) -> Unit,
) {
    val logs = unsaved.logs
    if (logs.isEmpty() && !unsaved.isUnreadable) return
    var isOpen by rememberSaveable { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.errorContainer) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val only = logs.singleOrNull()
            Text(
                when {
                    unsaved.isUnreadable -> stringResource(R.string.unsaved_unreadable)
                    only == null -> pluralStringResource(R.plurals.not_saved_count, logs.size, logs.size)
                    only.reason == ToldLog.Reason.SENT_AGAIN ->
                        stringResource(R.string.sending_again, whatWas(only.log))
                    else -> stringResource(R.string.not_saved_one, whatWas(only.log))
                },
                Modifier.weight(1f).padding(vertical = 8.dp),
            )
            if (logs.isNotEmpty()) {
                TextButton(onClick = { isOpen = true }) { Text(stringResource(R.string.see)) }
            }
        }
    }
    if (isOpen && logs.isNotEmpty()) UnsavedDialog(logs, onTryAgain, onForget) { isOpen = false }
}

@Composable
private fun UnsavedDialog(
    logs: List<ToldLog>,
    onTryAgain: (String) -> Unit,
    onForget: (String) -> Unit,
    onClose: () -> Unit,
) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(stringResource(R.string.not_saved_title)) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.not_saved_help))
            if (logs.any { it.reason == ToldLog.Reason.LOST }) {
                Text(stringResource(R.string.try_again_help))
            }
            for (told in logs) {
                key(told.log.id) {
                    HorizontalDivider()
                    Unsaved(told, { onTryAgain(told.log.id) }, { onForget(told.log.id) })
                }
            }
        }
    },
    confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.close)) } },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Unsaved(
    told: ToldLog,
    onTryAgain: () -> Unit,
    onForget: () -> Unit,
) {
    val log = told.log
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(whatWas(log), style = MaterialTheme.typography.titleMedium)
        val at = log.at.atZone(log.householdZone)
        Small(stringResource(R.string.logged_on, day(at.toLocalDate()), time(at.toLocalTime())))
        when (told.reason) {
            ToldLog.Reason.LOST -> Unit
            ToldLog.Reason.SENT_AGAIN -> Text(stringResource(R.string.is_sent_again))
            ToldLog.Reason.OVERTAKEN -> Text(stringResource(R.string.not_saved_overtaken))
            ToldLog.Reason.REMOVED -> Text(stringResource(R.string.not_saved_removed))
            ToldLog.Reason.SIGNED_OUT -> Text(stringResource(R.string.not_saved_signed_out))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (told.reason == ToldLog.Reason.LOST) {
                OutlinedButton(onClick = onTryAgain) { Text(stringResource(R.string.try_again)) }
            }
            if (told.reason != ToldLog.Reason.SENT_AGAIN) {
                TextButton(onClick = onForget) { Text(stringResource(R.string.remove_from_list)) }
            }
        }
    }
}
