package logre.app.start

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import logre.app.LogreApplication
import logre.app.R
import logre.app.data.AccessLostException
import logre.app.data.Households
import logre.app.data.JoinException
import logre.app.data.NoConnectionException
import logre.app.data.SavedHousehold
import logre.app.data.StorageException
import logre.app.ui.savedValue
import logre.domain.household.InviteCode
import logre.domain.household.JoinProblem

sealed interface StartState {
    data object Loading : StartState

    data object NoStorage : StartState

    data class Read(
        val household: SavedHousehold,
    ) : StartState
}

enum class StartStep { FOUND, JOIN }

/** Whether this phone has a household, and how it gets one. */
@OptIn(ExperimentalCoroutinesApi::class)
class StartViewModel(
    private val households: Households,
    saved: SavedStateHandle,
) : ViewModel() {
    private val attempts = MutableStateFlow(0)
    private val openStep = saved.savedValue<StartStep>("step")
    private val running = MutableStateFlow<Job?>(null)
    private val lastProblem = MutableStateFlow<Int?>(null)

    val step: StateFlow<StartStep?> = openStep.flow

    /** A text that explains why the last attempt failed. */
    val problem: StateFlow<Int?> = lastProblem.asStateFlow()

    val isWorking: StateFlow<Boolean> =
        running.map { it != null }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val state: StateFlow<StartState> =
        attempts
            .flatMapLatest {
                households.saved
                    .map<_, StartState> { StartState.Read(it) }
                    .catch { if (it is StorageException) emit(StartState.NoStorage) else throw it }
            }.stateIn(viewModelScope, SharingStarted.Eagerly, StartState.Loading)

    init {
        val read = state.filterIsInstance<StartState.Read>().map { it.household }
        viewModelScope.launch { offerToFinish(read.first()) }
        viewModelScope.launch {
            read
                .map { (it as? SavedHousehold.Present)?.joinedAt }
                .distinctUntilChanged()
                .drop(1)
                .collect { if (it != null) close() }
        }
    }

    /** Never founds without a tap, because the person may have given it up. */
    private fun offerToFinish(household: SavedHousehold) {
        val isNamed = (household as? SavedHousehold.Unfinished)?.name != null
        if (isNamed && openStep.value == null) openStep.value = StartStep.FOUND
    }

    fun readAgain() {
        attempts.value++
    }

    /** Whoever gives up waiting for one thing can do the other. */
    fun open(step: StartStep?) {
        running.value?.cancel()
        running.value = null
        lastProblem.value = null
        openStep.value = step
    }

    fun close() = open(null)

    fun found(name: String) = run(R.string.cannot_start) { households.found(name) }

    fun join(
        code: InviteCode,
        name: String,
    ) = run(R.string.join_no_connection) { households.join(code, name) }

    private fun run(
        @StringRes noConnection: Int,
        block: suspend () -> Unit,
    ) {
        if (running.value != null) return
        lastProblem.value = null
        val job =
            viewModelScope.launch(start = CoroutineStart.LAZY) {
                try {
                    block()
                } catch (_: NoConnectionException) {
                    lastProblem.value = noConnection
                } catch (_: StorageException) {
                    lastProblem.value = R.string.no_storage
                } catch (_: AccessLostException) {
                    lastProblem.value = R.string.access_lost
                } catch (e: JoinException) {
                    lastProblem.value = e.problem.text()
                }
            }
        running.value = job
        job.invokeOnCompletion { running.compareAndSet(job, null) }
        job.start()
    }

    companion object {
        val Factory =
            viewModelFactory {
                initializer {
                    val app = this[APPLICATION_KEY] as LogreApplication
                    StartViewModel(app.households, createSavedStateHandle())
                }
            }
    }
}

@StringRes
private fun JoinProblem.text(): Int =
    when (this) {
        JoinProblem.WRONG_CODE -> R.string.join_wrong_code
        JoinProblem.USED -> R.string.join_used
        JoinProblem.EXPIRED -> R.string.join_expired
        JoinProblem.NOT_VALID -> R.string.join_not_valid
        JoinProblem.HAS_HOUSEHOLD -> R.string.join_has_household
        JoinProblem.UNREADABLE -> R.string.join_unreadable
    }
