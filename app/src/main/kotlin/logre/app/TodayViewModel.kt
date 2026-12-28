package logre.app

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import logre.domain.DayPlan
import logre.domain.Dog
import logre.domain.DogRecord
import logre.domain.Meal
import logre.domain.MealEntry
import logre.domain.MealStatus
import logre.domain.ShownMeal
import logre.domain.givenAsPlanned
import logre.domain.mealsOn
import java.time.Clock
import java.time.LocalDate

/** One dog's day. */
data class ShownDay(
    val record: DogRecord,
    val date: LocalDate,
    val plan: DayPlan,
    val meals: List<ShownMeal>,
)

sealed interface TodayState {
    data object Loading : TodayState

    data object CannotStart : TodayState

    data object AccessLost : TodayState

    data class Ready(
        val session: Session,
        val dogs: List<Dog>,
        /** Null without dogs, and for a moment while one is being read. */
        val shown: ShownDay?,
        /** By user ID. Also those who were removed, because the history mentions them. */
        val names: Map<String, String>,
        val sent: Boolean,
        /** Everything was read from the server. Otherwise something may be missing or out of date. */
        val current: Boolean,
        val incomplete: Boolean,
    ) : TodayState
}

/** A log names the dog and the meal it was made for, also if the screen has moved on by then. */
interface TodayActions {
    fun tryAgain()

    fun select(dogId: String)

    fun given(
        dogId: String,
        shown: ShownMeal,
    )

    fun undo(
        dogId: String,
        shown: ShownMeal,
        entry: MealEntry,
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
class TodayViewModel(
    private val sessions: Sessions,
    private val dogs: DogRepository,
    private val meals: MealRepository,
    private val members: MemberRepository,
    private val clock: Clock,
    saved: SavedStateHandle,
) : ViewModel(),
    TodayActions {
    private val attempts = MutableStateFlow(0)
    private val selected = saved.getMutableStateFlow<String?>("dog", null)
    private val lastLogRefused = MutableStateFlow(false)

    val refused: StateFlow<Boolean> = lastLogRefused.asStateFlow()

    val state: StateFlow<TodayState> =
        attempts
            .flatMapLatest { observe() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MILLIS), TodayState.Loading)

    override fun tryAgain() {
        attempts.value++
    }

    override fun select(dogId: String) {
        selected.value = dogId
    }

    override fun given(
        dogId: String,
        shown: ShownMeal,
    ) {
        val ready = state.value as? TodayState.Ready ?: return
        val now = ready.latest(dogId, shown) ?: shown
        if (now.meal.status != MealStatus.NotLogged) return
        val entry = shown.givenAsPlanned(ready.session.uid, clock.instant())
        store { meals.log(ready.session, dogId, shown.meal.key, entry) }
    }

    override fun undo(
        dogId: String,
        shown: ShownMeal,
        entry: MealEntry,
    ) {
        val ready = state.value as? TodayState.Ready ?: return
        store { meals.correct(ready.session, dogId, shown.meal.key, entry, entry.copy(deleted = true)) }
    }

    /** The same meal as it is now. Null if the day or the dog on the screen has changed. */
    private fun TodayState.Ready.latest(
        dogId: String,
        meal: ShownMeal,
    ): ShownMeal? =
        shown
            ?.takeIf { it.record.dog.id == dogId }
            ?.meals
            ?.find { it.meal.key == meal.meal.key }

    /** Never waits for the server, which may be out of reach. What was stored shows in [state] at once. */
    private fun store(write: suspend () -> Unit) {
        lastLogRefused.value = false
        viewModelScope.launch {
            try {
                write()
            } catch (_: RefusedException) {
                lastLogRefused.value = true
            }
        }
    }

    private fun observe(): Flow<TodayState> =
        flow {
            if (state.value !is TodayState.Ready) emit(TodayState.Loading)
            val session = sessions.open()
            val list = dogs.observeDogs(session)
            val day =
                combine(list.shown(selected), clock.days(session), ::Pair).flatMapLatest { (dog, date) ->
                    if (dog == null) flowOf(null) else observeDay(session, dog, date)
                }
            emitAll(
                combine(list, day, members.observe(session)) { read, shown, everyone ->
                    TodayState.Ready(
                        session = session,
                        dogs = read.value,
                        shown = shown?.value,
                        names = everyone.associate { it.uid to it.name },
                        sent = read.sent && shown?.sent != false,
                        current = read.current && shown?.current != false,
                        incomplete = read.incomplete || shown?.incomplete == true,
                    )
                },
            )
        }.catch {
            when (it) {
                is NoConnectionException -> emit(TodayState.CannotStart)
                is AccessLostException -> emit(TodayState.AccessLost)
                else -> throw it
            }
        }

    private fun observeDay(
        session: Session,
        dog: Dog,
        date: LocalDate,
    ): Flow<Observed<ShownDay>> =
        combine(dogs.observeRecord(session, dog), meals.observe(session, dog.id, date)) { record, logged ->
            Observed(
                value = shownDay(record.value, date, logged.value),
                sent = record.sent && logged.sent,
                current = record.current && logged.current,
                incomplete = record.incomplete || logged.incomplete,
            )
        }

    private fun shownDay(
        record: DogRecord,
        date: LocalDate,
        logged: List<Meal>,
    ): ShownDay {
        val plan = record.plan(date)
        return ShownDay(record, date, plan, record.mealsOn(date, logged, plan))
    }

    companion object {
        val Factory =
            viewModelFactory {
                initializer {
                    val app = this[APPLICATION_KEY] as LogreApplication
                    TodayViewModel(
                        app.sessions,
                        app.dogs,
                        app.meals,
                        app.members,
                        app.clock,
                        createSavedStateHandle(),
                    )
                }
            }
    }
}
