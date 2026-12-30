package logre.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import logre.app.data.AppVersions
import logre.app.data.Session

/** Whether this app is too old for the household. Null until the phone has read what it knows about it. */
internal class VersionViewModel(
    versions: AppVersions,
    session: Session,
) : ViewModel() {
    val isTooOld: StateFlow<Boolean?> =
        versions.isTooOld(session).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        viewModelScope.launch { versions.follow(session) }
    }
}
