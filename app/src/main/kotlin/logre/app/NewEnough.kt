package logre.app

import androidx.compose.runtime.Composable
import logre.app.data.LogKeeper
import logre.app.ui.BarePage
import logre.app.ui.StartLoading
import logre.app.ui.UpdateNeeded

/** Shows [content] unless the app is too old for the household. What wasn't sent is still sent, and told about. */
@Composable
internal fun NewEnough(
    isTooOld: Boolean?,
    logs: LogKeeper,
    content: @Composable () -> Unit,
) = when (isTooOld) {
    null -> StartLoading()
    true -> Frame(logs) { BarePage { UpdateNeeded() } }
    false -> content()
}
