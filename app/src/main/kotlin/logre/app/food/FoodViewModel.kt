package logre.app.food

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
import logre.app.LogreApplication
import logre.app.data.AccessLostException
import logre.app.data.DogRepository
import logre.app.data.NoConnectionException
import logre.app.data.NotNotedException
import logre.app.data.RefusedException
import logre.app.data.STOP_AFTER_MILLIS
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.data.StorageException
import logre.app.data.days
import logre.app.data.shown
import logre.app.data.today
import logre.app.ui.savedValue
import logre.domain.dog.DogRecord
import logre.domain.dog.SettingValue
import logre.domain.food.AmountDraft
import logre.domain.food.Food
import logre.domain.food.FoodDraft
import logre.domain.food.FoodMixDraft
import logre.domain.food.MealSlotsDraft
import logre.domain.food.check
import logre.domain.food.mixForFirstFood
import logre.domain.food.savedMealSlots
import logre.domain.food.uses
import java.io.Serializable
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

sealed interface FoodState {
    data object Loading : FoodState

    data object CannotStart : FoodState

    data object AccessLost : FoodState

    data object NoStorage : FoodState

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

        /** The form's dog as it is now. Null while it is being read. */
        fun recordFor(form: FoodForm): DogRecord? = record?.takeIf { it.dog.id == form.before.dog.id }
    }
}

data class FoodForm(
    val kind: Kind,
    val session: Session,
    /** What the person was shown when they opened the form. It only tells what they changed, not how things are. */
    val before: DogRecord,
    /** Null for a new food, and when the form is about something else. */
    val food: Food? = null,
    /** The newest that the person has been told about. */
    val seen: DogRecord = before,
    val id: String = UUID.randomUUID().toString(),
) : Serializable {
    enum class Kind { FOOD, SHARES, MEALS, AMOUNT }

    /** The person has pressed save once, and been told what somebody else has changed. */
    val isWarned: Boolean get() = edited(seen) != edited(before)

    /** What this form changes, as it is in [record]. */
    fun edited(record: DogRecord): Any? =
        when (kind) {
            Kind.FOOD -> record.foods.find { it.id == food?.id }?.copy(updatedAt = Instant.EPOCH, updatedBy = null)
            Kind.SHARES -> record.foodMix
            Kind.MEALS -> record.savedMealSlots
            Kind.AMOUNT -> record.amount
        }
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

    /** Somebody has read the bag again, and it says the same. */
    fun confirmBag(
        dogId: String,
        shown: Food,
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
                is StorageException -> emit(FoodState.NoStorage)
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
        openForm.value = FoodForm(kind, ready.session, record, food)
    }

    fun closeForm() {
        openForm.value = null
    }

    /** Null while the dog is being read, and when the person must first be told what somebody else has changed. */
    private fun readyToSave(form: FoodForm): DogRecord? {
        val now = (state.value as? FoodState.Ready)?.recordFor(form) ?: return null
        if (form.edited(now) == form.edited(form.seen)) return now
        openForm.value = form.copy(seen = now)
        return null
    }

    fun save(draft: FoodDraft) {
        val form = openForm.value ?: return
        val now = readyToSave(form) ?: return
        val food = draft.check(form.food, dogs.newId(), clock.today(form.session)) ?: return
        val isCurrent = (state.value as? FoodState.Ready)?.current == true
        val mix = if (form.food == null && isCurrent) now.mixForFirstFood(food) else null
        if (food != form.food) store { dogs.saveFood(form.session, now.dog.id, form.food, food, mix) }
        closeForm()
    }

    fun save(draft: FoodMixDraft) = saveSetting({ it.foodMix }) { _, now -> draft.check(now) }

    fun save(draft: MealSlotsDraft) = saveSetting({ it.savedMealSlots }) { _, _ -> draft.check() }

    fun save(draft: AmountDraft) =
        saveSetting({ it.amount }) { form, now -> draft.check(now, clock.today(form.session)) }

    private fun saveSetting(
        inForce: (DogRecord) -> SettingValue?,
        checked: (FoodForm, DogRecord) -> SettingValue?,
    ) {
        val form = openForm.value ?: return
        val now = readyToSave(form) ?: return
        val value = checked(form, now) ?: return
        if (value != inForce(now)) store { dogs.addSetting(form.session, now.dog.id, value) }
        closeForm()
    }

    override fun confirmBag(
        dogId: String,
        shown: Food,
    ) {
        val (ready, _) = shown(dogId) ?: return tellNotSaved()
        val bag = shown.bag ?: return
        val read = shown.copy(bag = bag.copy(readOn = clock.today(ready.session)))
        store { dogs.saveFood(ready.session, dogId, shown, read) }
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
            } catch (_: NotNotedException) {
                tellNotSaved()
            } catch (_: RefusedException) {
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
