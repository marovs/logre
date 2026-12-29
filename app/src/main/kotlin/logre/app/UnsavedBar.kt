package logre.app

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
import logre.domain.RemovedFrom
import logre.domain.UnsavedLog
import logre.domain.UnsavedLogs

/** At the bottom, where it moves nothing when it comes. */
@Composable
internal fun UnsavedBar(
    unsaved: UnsavedLogs,
    onTryAgain: (String) -> Unit,
    onForget: (String) -> Unit,
) {
    val logs = unsaved.told
    if (logs.isEmpty()) return
    var isOpen by rememberSaveable { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.errorContainer) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val only = logs.singleOrNull()
            Text(
                if (only == null) {
                    pluralStringResource(R.plurals.not_saved_count, logs.size, logs.size)
                } else {
                    stringResource(
                        if (only.isWaiting) R.string.sending_again else R.string.not_saved_one,
                        whatWas(only),
                    )
                },
                Modifier.weight(1f).padding(vertical = 8.dp),
            )
            TextButton(onClick = { isOpen = true }) { Text(stringResource(R.string.see)) }
        }
    }
    if (isOpen) UnsavedDialog(logs, unsaved.removedFrom, onTryAgain, onForget) { isOpen = false }
}

@Composable
private fun UnsavedDialog(
    logs: List<UnsavedLog>,
    removedFrom: RemovedFrom?,
    onTryAgain: (String) -> Unit,
    onForget: (String) -> Unit,
    onClose: () -> Unit,
) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(stringResource(R.string.not_saved_title)) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.not_saved_help))
            if (logs.any { it.state == UnsavedLog.State.LOST && !it.isFrom(removedFrom) }) {
                Text(stringResource(R.string.try_again_help))
            }
            for (log in logs) {
                key(log.id) {
                    HorizontalDivider()
                    Unsaved(log, log.isFrom(removedFrom), { onTryAgain(log.id) }, { onForget(log.id) })
                }
            }
        }
    },
    confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.close)) } },
)

private fun UnsavedLog.isFrom(removedFrom: RemovedFrom?) = removedFrom == RemovedFrom(uid, householdId)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Unsaved(
    log: UnsavedLog,
    isRemoved: Boolean,
    onTryAgain: () -> Unit,
    onForget: () -> Unit,
) {
    val isOvertaken = log.state == UnsavedLog.State.OVERTAKEN
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(whatWas(log), style = MaterialTheme.typography.titleMedium)
        val at = log.at.atZone(log.householdZone)
        Small(stringResource(R.string.logged_on, day(at.toLocalDate()), time(at.toLocalTime())))
        when {
            isRemoved -> Text(stringResource(R.string.not_saved_removed))
            log.isWaiting -> Text(stringResource(R.string.is_sent_again))
            isOvertaken -> Text(stringResource(R.string.not_saved_overtaken))
        }
        if (!log.isWaiting) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isRemoved && !isOvertaken) {
                    OutlinedButton(onClick = onTryAgain) { Text(stringResource(R.string.try_again)) }
                }
                TextButton(onClick = onForget) { Text(stringResource(R.string.remove_from_list)) }
            }
        }
    }
}
