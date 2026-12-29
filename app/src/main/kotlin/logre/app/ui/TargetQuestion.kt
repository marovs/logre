package logre.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.app.food.Confirmation
import logre.domain.dog.TargetConfirmation

/** Asks about a target weight far from what the dog is expected to weigh, which may be a misplaced comma. */
@Composable
internal fun TargetQuestion(
    toConfirm: TargetConfirmation?,
    confirmed: TargetConfirmation?,
    onChange: (TargetConfirmation?) -> Unit,
) {
    if (toConfirm == null) return
    Text(
        stringResource(R.string.target_unexpected, kilos(toConfirm.targetGrams), kilos(toConfirm.expected)),
        color = MaterialTheme.colorScheme.error,
    )
    Confirmation(stringResource(R.string.target_is_meant), confirmed == toConfirm) { isMeant ->
        onChange(toConfirm.takeIf { isMeant })
    }
}
