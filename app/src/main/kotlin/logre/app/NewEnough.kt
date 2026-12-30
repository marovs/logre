package logre.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import logre.app.data.LogKeeper
import logre.app.data.SavedHousehold
import logre.app.ui.BarePage
import logre.app.ui.StartLoading
import logre.app.ui.UpdateNeeded

/** Listens to what the household of [present] asks for. */
@Composable
internal fun NewEnough(
    present: SavedHousehold.Present,
    logs: LogKeeper,
    factory: ViewModelProvider.Factory = ViewModels.version(present.session),
    content: @Composable () -> Unit,
) {
    val key = "version ${present.session.householdId} ${present.joinedAt}"
    val version: VersionViewModel = viewModel(key = key, factory = factory)
    val isTooOld by version.isTooOld.collectAsStateWithLifecycle()
    NewEnough(isTooOld, logs, content)
}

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
