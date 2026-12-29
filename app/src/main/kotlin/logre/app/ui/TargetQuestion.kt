package logre.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.domain.dog.TargetConfirmation

/**
 * Asks about a target weight far from what the dog is expected to weigh, which may be a misplaced comma. The form moves
 * here when it [stopsSaving].
 */
@Composable
internal fun TargetQuestion(
    toConfirm: TargetConfirmation?,
    confirmed: TargetConfirmation?,
    stopsSaving: Boolean,
    onChange: (TargetConfirmation?) -> Unit,
) {
    if (toConfirm == null) return
    val question = stringResource(R.string.target_unexpected, kilos(toConfirm.targetGrams), kilos(toConfirm.expected))
    Column(Modifier.showsMistake(question.takeIf { stopsSaving })) {
        FormProblem(question)
        Confirmation(stringResource(R.string.target_is_meant), confirmed == toConfirm) { isMeant ->
            onChange(toConfirm.takeIf { isMeant })
        }
    }
}
