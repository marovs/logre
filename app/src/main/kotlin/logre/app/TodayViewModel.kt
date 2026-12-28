package logre.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import logre.domain.Meal
import logre.domain.MealKey
import java.time.Clock
import java.time.ZoneId
import kotlin.time.Duration.Companion.seconds

sealed interface TodayState {
    data object Loading : TodayState

    data object CannotStart : TodayState

    data object AccessLost : TodayState

    data class Ready(
        val session: Session,
        val dinner: Meal,
        val sent: Boolean,
        val current: Boolean,
    ) : TodayState
}

@OptIn(ExperimentalCoroutinesApi::class)
class TodayViewModel(
    private val sessions: Sessions,
    private val meals: MealRepository,
    private val clock: Clock,
) : ViewModel() {
    private val attempts = MutableStateFlow(0)
    private val lastLogRefused = MutableStateFlow(false)

    val refused: StateFlow<Boolean> = lastLogRefused.asStateFlow()

    val state: StateFlow<TodayState> =
        attempts
            .flatMapLatest { today() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MILLIS), TodayState.Loading)

    fun tryAgain() {
        attempts.value++
    }

    fun given(shown: TodayState.Ready) {
        viewModelScope.launch {
            lastLogRefused.value = false
            try {
                meals.logGiven(shown.session, shown.dinner.key)
            } catch (_: RefusedException) {
                lastLogRefused.value = true
            }
        }
    }

    private fun today() =
        flow {
            emit(TodayState.Loading)
            val session = sessions.open()
            emitAll(
                dinnerOfTheDay(session.timeZone)
                    .flatMapLatest { meals.observe(session, it) }
                    .map { TodayState.Ready(session, it.meal, it.sent, it.current) },
            )
        }.catch {
            when (it) {
                is NoConnectionException -> emit(TodayState.CannotStart)
                is AccessLostException -> emit(TodayState.AccessLost)
                else -> throw it
            }
        }

    private fun dinnerOfTheDay(timeZone: ZoneId) =
        flow {
            while (true) {
                emit(MealKey.at(clock.instant(), timeZone, "dinner"))
                delay(DAY_CHECK)
            }
        }.distinctUntilChanged()

    companion object {
        private const val STOP_AFTER_MILLIS = 5_000L
        private val DAY_CHECK = 30.seconds

        val Factory =
            viewModelFactory {
                initializer {
                    val app = this[APPLICATION_KEY] as LogreApplication
                    TodayViewModel(app.sessions, app.meals, app.clock)
                }
            }
    }
}
