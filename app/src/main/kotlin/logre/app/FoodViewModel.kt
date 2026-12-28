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
import logre.domain.AmountDraft
import logre.domain.DogRecord
import logre.domain.Food
import logre.domain.FoodDraft
import logre.domain.FoodMixDraft
import logre.domain.MealSlotsDraft
import logre.domain.SettingValue
import logre.domain.check
import logre.domain.mixForFirstFood
import logre.domain.savedMealSlots
import logre.domain.uses
import java.io.Serializable
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

sealed interface FoodState {
    data object Loading : FoodState

    data object CannotStart : FoodState

    data object AccessLost : FoodState

    data class Ready(
        val session: Session,
        /** Null while it is being read. */
        val record: DogRecord?,
        val today: LocalDate,
        val sent: Boolean,
        val current: Boolean,
    ) : FoodState {
        /** Foods and meals that aren't on this phone may still be on the server, and must not be entered twice. */
        val isMissingHere: Boolean
            get() = !current && record != null && (record.foodMix == null || record.savedMealSlots == null)
    }
}

data class FoodForm(
    val kind: Kind,
    val session: Session,
    val today: LocalDate,
    /** What the person was shown when they opened the form. */
    val before: DogRecord,
    /** Null for a new food, and when the form is about something else. */
    val food: Food? = null,
    val id: String = UUID.randomUUID().toString(),
) : Serializable {
    enum class Kind { FOOD, SHARES, MEALS, AMOUNT }
}

/** A change names the dog it was made for, and is not saved if another dog is shown by then. */
interface FoodActions {
    fun tryAgain()

    fun open(
        dogId: String,
        kind: FoodForm.Kind,
        food: Food? = null,
    )

    fun setDeleted(
        dogId: String,
        shown: Food,
        deleted: Boolean,
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
class FoodViewModel(
    private val sessions: Sessions,
    private val dogs: DogRepository,
    private val clock: Clock,
    saved: SavedStateHandle,
) : ViewModel(),
    FoodActions {
    private val attempts = MutableStateFlow(0)
    private val selected = saved.getMutableStateFlow<String?>("dog", null)
    private val lastChangeRefused = MutableStateFlow(false)
    private val openForm = saved.savedValue<FoodForm>("form")

    val refused: StateFlow<Boolean> = lastChangeRefused.asStateFlow()
    val form: StateFlow<FoodForm?> = openForm.flow

    val state: StateFlow<FoodState> =
        attempts
            .flatMapLatest { observe() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MILLIS), FoodState.Loading)

    private fun observe(): Flow<FoodState> =
        flow {
            if (state.value !is FoodState.Ready) emit(FoodState.Loading)
            val session = sessions.open()
            val record =
                dogs.observeDogs(session).shown(selected).flatMapLatest { dog ->
                    if (dog == null) flowOf(null) else dogs.observeRecord(session, dog)
                }
            emitAll(
                combine(record, clock.days(session)) { read, today ->
                    FoodState.Ready(session, read?.value, today, read?.sent != false, read?.current != false)
                },
            )
        }.catch {
            when (it) {
                is NoConnectionException -> emit(FoodState.CannotStart)
                is AccessLostException -> emit(FoodState.AccessLost)
                else -> throw it
            }
        }

    override fun tryAgain() {
        attempts.value++
    }

    fun select(dogId: String) {
        if (selected.value != dogId) closeForm()
        selected.value = dogId
    }

    private fun shown(dogId: String): Pair<FoodState.Ready, DogRecord>? {
        val ready = state.value as? FoodState.Ready
        val record = ready?.record?.takeIf { it.dog.id == dogId }
        return if (record == null) null else ready to record
    }

    override fun open(
        dogId: String,
        kind: FoodForm.Kind,
        food: Food?,
    ) {
        val (ready, record) = shown(dogId) ?: return
        openForm.value = FoodForm(kind, ready.session, clock.today(ready.session), record, food)
    }

    fun closeForm() {
        openForm.value = null
    }

    fun save(draft: FoodDraft) {
        val form = openForm.value ?: return
        val dogId = form.before.dog.id
        val food = draft.check(form.food, dogs.newId(), clock.today(form.session)) ?: return
        val isNew = form.food == null
        val mix = if (isNew) shown(dogId)?.takeIf { it.first.current }?.second?.mixForFirstFood(food) else null
        if (food != form.food) store { dogs.saveFood(form.session, dogId, form.food, food, mix) }
        closeForm()
    }

    fun save(draft: FoodMixDraft) = saveSetting({ it.foodMix }) { draft.check(it.before) }

    fun save(draft: MealSlotsDraft) = saveSetting({ it.savedMealSlots }) { draft.check() }

    fun save(draft: AmountDraft) = saveSetting({ it.amount }) { draft.check(it.before, clock.today(it.session)) }

    /** Stores nothing if the person kept what was shown, so that a newer change by someone else stays. */
    private fun saveSetting(
        shown: (DogRecord) -> SettingValue?,
        checked: (FoodForm) -> SettingValue?,
    ) {
        val form = openForm.value ?: return
        val value = checked(form) ?: return
        if (value != shown(form.before)) store { dogs.addSetting(form.session, form.before.dog.id, value) }
        closeForm()
    }

    override fun setDeleted(
        dogId: String,
        shown: Food,
        deleted: Boolean,
    ) {
        val (ready, record) = shown(dogId) ?: return tellNotSaved()
        if (deleted && record.uses(shown.id)) return tellNotSaved()
        store { dogs.saveFood(ready.session, dogId, shown, shown.copy(deleted = deleted)) }
    }

    /** Never waits for the server, which may be out of reach. What was stored shows in [state] at once. */
    private fun store(write: suspend () -> Unit) {
        lastChangeRefused.value = false
        viewModelScope.launch {
            try {
                write()
            } catch (_: RefusedException) {
                tellNotSaved()
            }
        }
    }

    private fun tellNotSaved() {
        lastChangeRefused.value = true
    }

    companion object {
        val Factory =
            viewModelFactory {
                initializer {
                    val app = this[APPLICATION_KEY] as LogreApplication
                    FoodViewModel(app.sessions, app.dogs, app.clock, createSavedStateHandle())
                }
            }
    }
}
