package logre.app.start

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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

    /** The person chooses the way on, so that the phone never forgets its household in silence. */
    data class Damaged(
        val hasCopy: Boolean,
    ) : StartState

    data class Read(
        val household: SavedHousehold,
    ) : StartState
}

enum class StartStep { FOUND, JOIN, JOINED }

private const val FOUNDED_HERE = 0L

private data class Attempt(
    val number: Int,
    /** Found while founding or joining, when what was read before still looks fine. */
    val damage: StartState.Damaged? = null,
)

private fun StorageException.damaged() = damage?.let { StartState.Damaged(it.hasCopy) }

/** Whether this phone has a household, and how it gets one. */
@OptIn(ExperimentalCoroutinesApi::class)
class StartViewModel(
    private val households: Households,
    saved: SavedStateHandle,
) : ViewModel() {
    private val attempt = MutableStateFlow(Attempt(0))
    private val openStep = saved.savedValue<StartStep>("step")
    private val lastJoinedAt = saved.savedValue<Long>("joinedAt")
    private val running = MutableStateFlow<Job?>(null)
    private val lastProblem = MutableStateFlow<Int?>(null)

    val step: StateFlow<StartStep?> = openStep.flow

    /** A text that explains why the last attempt failed. */
    val problem: StateFlow<Int?> = lastProblem.asStateFlow()

    val isWorking: StateFlow<Boolean> =
        running.map { it != null }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val state: StateFlow<StartState> =
        attempt
            .flatMapLatest { attempt ->
                if (attempt.damage != null) return@flatMapLatest flowOf(attempt.damage)
                households.saved
                    .map<_, StartState> { StartState.Read(it) }
                    .catch { if (it is StorageException) emit(it.damaged() ?: StartState.NoStorage) else throw it }
            }.stateIn(viewModelScope, SharingStarted.Eagerly, StartState.Loading)

    init {
        val read = state.filterIsInstance<StartState.Read>().map { it.household }
        viewModelScope.launch { offerToFinish(read.first()) }
        viewModelScope.launch {
            var isAtStart = true
            read.map { (it as? SavedHousehold.Present)?.joinedAt }.distinctUntilChanged().collect { joinedAt ->
                val isNew = if (isAtStart) gotInMeanwhile(joinedAt) else joinedAt != null
                if (isNew) open(if (joinedAt == FOUNDED_HERE) null else StartStep.JOINED)
                isAtStart = false
                lastJoinedAt.value = joinedAt
            }
        }
    }

    /** Android may end the app while the server answers. Without this, the form asks for the code once more. */
    private fun gotInMeanwhile(joinedAt: Long?) =
        openStep.value == StartStep.JOIN && joinedAt != null && joinedAt != lastJoinedAt.value

    /** Never founds without a tap, because the person may have given it up. */
    private fun offerToFinish(household: SavedHousehold) {
        val isNamed = (household as? SavedHousehold.Unfinished)?.name != null
        if (isNamed && openStep.value == null) openStep.value = StartStep.FOUND
    }

    fun readAgain() = attempt.update { Attempt(it.number + 1) }

    /** Whoever gives up waiting for one thing can do the other. */
    fun open(step: StartStep?) {
        running.value?.cancel()
        running.value = null
        lastProblem.value = null
        openStep.value = step
    }

    fun close() = open(null)

    fun found(name: String) = run(R.string.cannot_start_problem) { households.found(name) }

    fun join(
        code: InviteCode,
        name: String,
    ) = run(R.string.join_no_connection) { households.join(code, name) }

    fun repair() =
        run(R.string.no_storage_problem) {
            households.repair()
            readAgain()
        }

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
                } catch (e: StorageException) {
                    val damage = e.damaged()
                    if (damage == null) lastProblem.value = R.string.no_storage_problem
                    if (damage != null) attempt.update { Attempt(it.number + 1, damage) }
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
