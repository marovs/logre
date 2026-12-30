package logre.app.food

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import logre.app.data.AccessLostException
import logre.app.data.Contacts
import logre.app.data.DogRepository
import logre.app.data.NoConnectionException
import logre.app.data.NotNotedException
import logre.app.data.PageRead
import logre.app.data.RefusedException
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.data.StorageException
import logre.app.data.contact
import logre.app.data.days
import logre.app.data.shown
import logre.app.data.today
import logre.app.ui.savedValue
import logre.domain.contact.Contact
import logre.domain.dog.Amount
import logre.domain.dog.ChangedBy
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.MealSlots
import logre.domain.dog.SettingValue
import logre.domain.dog.TreatShare
import logre.domain.dog.Versioned
import logre.domain.dog.asItCame
import logre.domain.dog.foodChangedBy
import logre.domain.dog.settingChangedBy
import logre.domain.food.AmountDraft
import logre.domain.food.ChangeDaysDraft
import logre.domain.food.Food
import logre.domain.food.FoodChangeDraft
import logre.domain.food.FoodDraft
import logre.domain.food.FoodMixDraft
import logre.domain.food.MealSlotsDraft
import logre.domain.food.PlanChange
import logre.domain.food.StopChangeDraft
import logre.domain.food.TreatShareDraft
import logre.domain.food.Undoable
import logre.domain.food.cancelledChange
import logre.domain.food.check
import logre.domain.food.isUndone
import logre.domain.food.mixForFirstFood
import logre.domain.food.needs
import logre.domain.food.pausedChange
import logre.domain.food.savedMealSlots
import logre.domain.food.settledOn
import logre.domain.food.undo
import logre.domain.food.undoable
import logre.domain.food.with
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
        /** As it is stored. Null while it is being read. */
        val record: DogRecord?,
        val today: LocalDate,
        val sent: Boolean,
        val contact: Contact,
        /** With what has been saved here but isn't stored yet. Only for forms and what is saved. */
        val expected: DogRecord? = record,
        val under: Set<Versioned> = emptySet(),
        val undoable: Undoable = Undoable(),
    ) : FoodState {
        val current: Boolean get() = contact == Contact.UpToDate

        /** Foods and meals that aren't on this phone may still be on the server, and must not be entered twice. */
        val isMissingHere: Boolean
            get() = !current && record != null && (record.foodMix == null || record.savedMealSlots == null)

        /** New foods that have been saved here but aren't stored yet. */
        val coming: List<Food>
            get() = expected?.foods.orEmpty().filterNot { food -> record?.foods.orEmpty().any { it.id == food.id } }

        /** The form's dog as it is now. Null while it is being read. */
        fun recordFor(form: FoodForm): DogRecord? = expected?.takeIf { it.dog.id == form.before.dog.id }
    }
}

data class FoodForm(
    val kind: Kind,
    val session: Session,
    /** What the person was shown when they opened the form. It only tells what they changed, not how things are. */
    val before: DogRecord,
    val openedOn: LocalDate,
    /** Null for a new food, and when the form is about something else. */
    val food: Food? = null,
    /** What this person's own changes were built on, and are back at if they are never stored. */
    val under: Set<Versioned> = emptySet(),
    /** The newest that the person has been told about. */
    val seen: DogRecord = before,
    val seenOn: LocalDate = openedOn,
    /** Becomes the ID of a new food, so that the same form can't add two. */
    val id: String = UUID.randomUUID().toString(),
) : Serializable {
    enum class Kind { FOOD, SHARES, MEALS, AMOUNT, START_CHANGE, CHANGE_DAYS, STOP_CHANGE, TREATS }

    /** The person has pressed save once, and been told what has changed. */
    val isWarned: Boolean get() = edited(seen, seenOn) != edited(before, openedOn)

    /**
     * What this form changes, as it is in [record]. When a food change is over, the share that was typed for the old
     * food no longer means both of them, so the shares are others on another [day] although nobody has saved anything.
     */
    fun edited(
        record: DogRecord,
        day: LocalDate,
    ): Any? =
        when (kind) {
            Kind.FOOD -> record.foods.find { it.id == food?.id }?.unstamped()
            Kind.SHARES -> record.foodMix?.settledOn(day)
            Kind.START_CHANGE, Kind.CHANGE_DAYS, Kind.STOP_CHANGE -> record.foodMix
            Kind.MEALS -> record.savedMealSlots
            Kind.AMOUNT -> record.amount
            Kind.TREATS -> record.treatShare
        }

    /** Null while it is as it was shown when the form was opened. */
    fun changedBy(
        now: DogRecord,
        today: LocalDate,
    ): ChangedBy? {
        if (edited(now, today) == edited(before, openedOn) || isOnlyOver(now, today)) return null
        return when (kind) {
            Kind.FOOD -> food?.let { now.foodChangedBy(before, under, session.uid, it.id) }
            Kind.SHARES, Kind.START_CHANGE, Kind.CHANGE_DAYS, Kind.STOP_CHANGE ->
                now.settingChangedBy(before, under, session.uid) { it is FoodMix }
            Kind.MEALS -> now.settingChangedBy(before, under, session.uid) { it is MealSlots }
            Kind.AMOUNT -> now.settingChangedBy(before, under, session.uid) { it is Amount }
            Kind.TREATS -> now.settingChangedBy(before, under, session.uid) { it is TreatShare }
        }
    }

    /** The food change was over while the form was open, and nobody has changed anything. */
    fun isOnlyOver(
        now: DogRecord,
        today: LocalDate,
    ): Boolean = kind == Kind.SHARES && now.foodMix == before.foodMix && edited(now, today) != edited(before, openedOn)

    private fun Food.unstamped() = copy(updatedAt = Instant.EPOCH, updatedBy = null)

    /** Only a food is stored field by field, and what the person sees of a lost change is stored too. */
    fun keepsWhatIsStored(now: DogRecord): Boolean =
        kind == Kind.FOOD && foodBefore(now)?.unstamped() != edited(now, openedOn)

    /** The food that what was typed is compared with. */
    fun foodBefore(now: DogRecord): Food? {
        val latest = now.foods.find { it.id == food?.id }
        return if (latest == null) food else food?.asItCame(latest, under)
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

    /** Takes the change of a setting back, or brings back one that was undone. */
    fun undo(
        dogId: String,
        change: PlanChange,
    )

    /** Keeps today's shares until somebody resumes the food change. Stores nothing when it isn't as it was [shown]. */
    fun pauseChange(
        dogId: String,
        shown: FoodMix,
    )

    /** Takes back a food change that hasn't begun. */
    fun cancelChange(
        dogId: String,
        shown: FoodMix,
    )

    /** Somebody has read the bag again, and it says the same. Does nothing when its figures are being replaced. */
    fun confirmBag(
        dogId: String,
        shown: Food,
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
class FoodViewModel(
    private val sessions: Sessions,
    private val dogs: DogRepository,
    private val contacts: Contacts,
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
            .stateIn(viewModelScope, contacts.whileWatched(), FoodState.Loading)

    private fun observe(): Flow<FoodState> =
        flow {
            val before = state.value as? FoodState.Ready
            if (before == null) emit(FoodState.Loading)
            val read = { page: FoodState.Ready -> PageRead(page.record?.run { dog.id }, page.current) }
            emitAll(
                contacts
                    .open(sessions, before, FoodState.Ready::session, read, keeps = false, ::observe)
                    .map { (page, contact) -> page.copy(contact = contact) },
            )
        }.catch {
            when (it) {
                is NoConnectionException -> emit(FoodState.CannotStart)
                is AccessLostException -> emit(FoodState.AccessLost)
                is StorageException -> emit(FoodState.NoStorage)
                else -> throw it
            }
        }

    private fun observe(session: Session): Flow<FoodState.Ready> {
        val list = dogs.observeDogs(session)
        val record =
            list.shown(selected).flatMapLatest { dog ->
                if (dog == null) flowOf(null) else dogs.observeRecord(session, dog)
            }
        return combine(list, record, clock.days(session)) { all, read, today ->
            FoodState.Ready(
                session = session,
                record = read?.value,
                today = today,
                sent = read?.sent != false,
                contact = contact(all.current && (read?.current ?: all.value.isEmpty())),
                expected = read?.expected,
                under = read?.under.orEmpty(),
                undoable = read?.value?.undoable(today, clock.instant()) ?: Undoable(),
            )
        }.onEach { ready -> closeIfAdded(ready.expected?.foods.orEmpty()) }
    }

    /** The form comes back after it was saved, if the app was ended before Android noted that it was closed. */
    private fun closeIfAdded(foods: List<Food>) {
        val form = openForm.value ?: return
        if (form.food == null && foods.any { it.id == form.id }) closeForm()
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
        val record = ready?.expected?.takeIf { it.dog.id == dogId }
        return if (record == null) null else ready to record
    }

    override fun open(
        dogId: String,
        kind: FoodForm.Kind,
        food: Food?,
    ) {
        val (ready, record) = shown(dogId) ?: return
        lastChangeRefused.value = false
        openForm.value =
            FoodForm(
                kind,
                ready.session,
                record,
                ready.today,
                food?.let { record.latest(it) },
                ready.under,
                id = dogs.newId(),
            )
    }

    private fun DogRecord.latest(shown: Food) = foods.find { it.id == shown.id } ?: shown

    fun closeForm() {
        openForm.value = null
    }

    /** Null while the dog is being read, and when the person must first be told what has changed. */
    private fun readyToSave(form: FoodForm): DogRecord? {
        val ready = state.value as? FoodState.Ready
        val now = ready?.recordFor(form) ?: return null
        if (form.edited(now, ready.today) == form.edited(form.seen, form.seenOn)) return now
        openForm.value = form.copy(seen = now, seenOn = ready.today)
        return null
    }

    fun save(draft: FoodDraft) {
        val form = openForm.value ?: return
        val now = readyToSave(form) ?: return
        val before = form.foodBefore(now)
        val food = draft.check(before, form.id, clock.today(form.session)) ?: return
        val isCurrent = (state.value as? FoodState.Ready)?.current == true
        val mix = if (before == null && isCurrent) now.mixForFirstFood(food) else null
        if (food != before) store { dogs.saveFood(form.session, now.dog.id, before, food, mix) }
        closeForm()
    }

    fun save(draft: FoodMixDraft) = saveMix { now, today -> draft.check(now, today) }

    fun save(draft: FoodChangeDraft) = saveMix { now, today -> draft.check(now, today) }

    fun save(draft: ChangeDaysDraft) = saveMix { now, today -> draft.check(now, today) }

    fun save(draft: StopChangeDraft) = saveMix { now, today -> draft.check(now, today) }

    /** The steps follow the date, so nothing is stored in the moment when another day than the one shown has begun. */
    private fun saveMix(checked: (DogRecord, LocalDate) -> FoodMix?) =
        saveSetting({ it.foodMix }) { form, now ->
            val today = clock.today(form.session)
            if (today == (state.value as? FoodState.Ready)?.today) checked(now, today) else null
        }

    fun save(draft: MealSlotsDraft) = saveSetting({ it.savedMealSlots }) { _, _ -> draft.check() }

    fun save(draft: AmountDraft) =
        saveSetting({ it.amount }) { form, now -> draft.check(now, clock.today(form.session)) }

    fun save(draft: TreatShareDraft) =
        saveSetting({ it.treatShare }) { form, now -> draft.check(now, clock.today(form.session)) }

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

    override fun undo(
        dogId: String,
        change: PlanChange,
    ) {
        lastChangeRefused.value = false
        val (ready, record) = shown(dogId) ?: return tellNotSaved()
        if (record.isUndone(change)) return
        val now = clock.instant()
        val (setting, undone) =
            when (change) {
                is PlanChange.BySetting -> change.setting to record.undo(change, clock.today(ready.session), now)
                is PlanChange.MealsTomorrow -> change.setting to record.undo(change, now)
                is PlanChange.SharesAhead ->
                    change.setting to record.undo(change, clock.today(ready.session), now)
                else -> return
            }
        if (undone == null) return tellNotSaved()
        store { dogs.change(ready.session, dogId, setting, undone) }
    }

    override fun pauseChange(
        dogId: String,
        shown: FoodMix,
    ) = change(dogId, shown) { record, today -> record.pausedChange(today) }

    override fun cancelChange(
        dogId: String,
        shown: FoodMix,
    ) = change(dogId, shown) { record, today -> record.cancelledChange(today) }

    private fun change(
        dogId: String,
        shown: FoodMix,
        changed: (DogRecord, LocalDate) -> FoodMix?,
    ) {
        lastChangeRefused.value = false
        val (ready, record) = shown(dogId) ?: return tellNotSaved()
        val mix = changed(record.with(shown), ready.today)
        if (mix != null && record.foodMix == mix) return
        val isAsShown = record.foodMix == shown && ready.today == clock.today(ready.session)
        if (mix == null || !isAsShown) return tellNotSaved()
        store { dogs.addSetting(ready.session, dogId, mix) }
    }

    override fun confirmBag(
        dogId: String,
        shown: Food,
    ) {
        lastChangeRefused.value = false
        val (ready, record) = shown(dogId) ?: return tellNotSaved()
        val bag = shown.bag ?: return
        if (record.latest(shown).bag != bag) return
        val read = shown.copy(bag = bag.copy(readOn = clock.today(ready.session)))
        store { dogs.saveFood(ready.session, dogId, shown, read) }
    }

    override fun setDeleted(
        dogId: String,
        shown: Food,
        deleted: Boolean,
    ) {
        lastChangeRefused.value = false
        val (ready, record) = shown(dogId) ?: return tellNotSaved()
        if (deleted && record.needs(shown.id, ready.today)) return tellNotSaved()
        store { dogs.saveFood(ready.session, dogId, shown, shown.copy(deleted = deleted)) }
    }

    /**
     * Never waits for the server, which may be out of reach. That an earlier change wasn't saved is still told, because
     * it may have failed while a form hid the message.
     */
    private fun store(write: suspend () -> Unit) {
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
}
