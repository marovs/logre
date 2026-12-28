package logre.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import logre.domain.AdultWeightQuestion
import logre.domain.Dog
import logre.domain.DogDraft
import logre.domain.DogRecord
import logre.domain.Weight
import logre.domain.WeightDraft
import logre.domain.WeightOutcome
import logre.domain.adultWeightQuestions
import logre.domain.changeDog
import logre.domain.changeWeight
import logre.domain.check
import logre.domain.corrected
import logre.domain.decided
import logre.domain.measuredAt
import logre.domain.parseWeight
import logre.domain.problems
import java.time.Clock
import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds

sealed interface DogState {
    data object Loading : DogState

    data object CannotStart : DogState

    data object AccessLost : DogState

    data class Ready(
        val session: Session,
        val dogs: List<Dog>,
        /** Null without dogs, and for a moment while one is being read. */
        val shown: DogRecord?,
        val adultWeightQuestions: Set<AdultWeightQuestion>,
        val today: LocalDate,
        val sent: Boolean,
        val current: Boolean,
        val incomplete: Boolean,
    ) : DogState
}

/** What the last change on this phone led to. */
data class DogNotice(
    val dogId: String,
    val usedBefore: Weight?,
    val usedAfter: Weight?,
    /** Storing this takes the change back. */
    val undo: Weight? = null,
)

/** A weight that got a stored yes to keep the food where it was, but that a person should look at. */
data class KeptWeight(
    val dogId: String,
    val weight: Weight,
    val outcome: WeightOutcome,
)

data class DogForm(
    val session: Session,
    val today: LocalDate,
    /** What the person was shown when they started editing. Null for a new dog. */
    val before: DogRecord?,
)

interface DogActions {
    fun tryAgain()

    fun select(dogId: String)

    fun startAdding()

    fun startEditing()

    fun log(draft: WeightDraft)

    fun correct(
        shown: Weight,
        draft: WeightDraft,
    )

    fun setDeleted(
        shown: Weight,
        deleted: Boolean,
    )

    fun decide(
        shown: Weight,
        use: Boolean,
    )

    fun keepAdultWeight()

    fun closeNotice()

    fun closeKept()
}

@OptIn(ExperimentalCoroutinesApi::class)
class DogViewModel(
    private val sessions: Sessions,
    private val dogs: DogRepository,
    private val clock: Clock,
) : ViewModel(),
    DogActions {
    private val attempts = MutableStateFlow(0)
    private val selected = MutableStateFlow<String?>(null)
    private val lastChangeRefused = MutableStateFlow(false)
    private val lastNotice = MutableStateFlow<DogNotice?>(null)
    private val keptWeight = MutableStateFlow<KeptWeight?>(null)
    private val openForm = MutableStateFlow<DogForm?>(null)

    val refused: StateFlow<Boolean> = lastChangeRefused.asStateFlow()
    val notice: StateFlow<DogNotice?> = lastNotice.asStateFlow()
    val kept: StateFlow<KeptWeight?> = keptWeight.asStateFlow()
    val form: StateFlow<DogForm?> = openForm.asStateFlow()

    val state: StateFlow<DogState> =
        attempts
            .flatMapLatest { observe() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MILLIS), DogState.Loading)

    private fun observe(): Flow<DogState> =
        flow {
            emit(DogState.Loading)
            val session = sessions.open()
            val list = dogs.observeDogs(session)
            val record =
                combine(list, selected) { read, id -> read.value.find { it.id == id } ?: read.value.firstOrNull() }
                    .distinctUntilChanged()
                    .flatMapLatest { dog -> if (dog == null) flowOf(null) else dogs.observeRecord(session, dog) }
            emitAll(combine(list, record, days(session)) { read, shown, today -> ready(session, read, shown, today) })
        }.catch {
            when (it) {
                is NoConnectionException -> emit(DogState.CannotStart)
                is AccessLostException -> emit(DogState.AccessLost)
                else -> throw it
            }
        }

    private fun ready(
        session: Session,
        list: Observed<List<Dog>>,
        record: Observed<DogRecord>?,
        today: LocalDate,
    ) = DogState.Ready(
        session = session,
        dogs = list.value,
        shown = record?.value,
        adultWeightQuestions = record?.value?.adultWeightQuestions(clock).orEmpty(),
        today = today,
        sent = list.sent && record?.sent != false,
        current = list.current && record?.current != false,
        incomplete = list.incomplete || record?.incomplete == true,
    )

    private fun today(session: Session) = clock.instant().atZone(session.timeZone).toLocalDate()

    private fun days(session: Session) =
        flow {
            while (true) {
                emit(today(session))
                delay(DAY_CHECK)
            }
        }.distinctUntilChanged()

    override fun tryAgain() {
        attempts.value++
    }

    override fun select(dogId: String) {
        selected.value = dogId
    }

    override fun startAdding() {
        val session = (state.value as? DogState.Ready)?.session ?: return
        openForm.value = DogForm(session, today(session), before = null)
    }

    override fun startEditing() {
        val ready = state.value as? DogState.Ready ?: return
        openForm.value = DogForm(ready.session, today(ready.session), ready.shown ?: return)
    }

    fun closeForm() {
        openForm.value = null
    }

    /** A new dog also needs its first [weight]. */
    fun save(
        draft: DogDraft,
        weight: WeightDraft?,
    ) {
        val form = openForm.value ?: return
        val today = today(form.session)
        val checked = draft.check(today, form.before) ?: return
        if (form.before != null) {
            val change = form.before.changeDog(checked)
            showUsed(change.after.id, change.usedBefore, change.usedAfter, undo = null)
            store { dogs.change(form.session, change) }
        } else {
            if (weight == null || weight.problems(checked.birthDate, today).isNotEmpty()) return
            val dog =
                Dog(
                    id = dogs.newId(),
                    name = checked.name,
                    birthDate = checked.birthDate,
                    sex = checked.sex,
                    breed = checked.breed,
                    createdAt = clock.instant(),
                )
            val first = newWeight(form.session, weight) ?: return
            selected.value = dog.id
            store { dogs.add(form.session, dog, listOf(checked.adultWeight, checked.lifeStage), first) }
        }
        closeForm()
    }

    private fun newWeight(
        session: Session,
        draft: WeightDraft,
    ): Weight? {
        val now = clock.instant()
        return Weight(
            id = dogs.newId(),
            grams = parseWeight(draft.kilos) ?: return null,
            measuredAt = measuredAt(draft.date, now, session.timeZone),
            createdAt = now,
        )
    }

    override fun log(draft: WeightDraft) =
        changeWeight { ready, record ->
            newWeight(ready.session, draft)?.takeIf { draft.isValidFor(record, ready.session) }
        }

    override fun correct(
        shown: Weight,
        draft: WeightDraft,
    ) = changeWeight { ready, record ->
        val grams = parseWeight(draft.kilos)
        if (grams == null || !draft.isValidFor(record, ready.session)) return@changeWeight null
        val measuredAt = measuredAt(draft.date, clock.instant(), ready.session.timeZone, shown.measuredAt)
        record.latest(shown)?.corrected(shown, grams, measuredAt)
    }

    override fun setDeleted(
        shown: Weight,
        deleted: Boolean,
    ) = changeWeight { _, record -> record.latest(shown)?.copy(deleted = deleted) }

    override fun decide(
        shown: Weight,
        use: Boolean,
    ) = changeWeight { _, record -> record.latest(shown)?.decided(use, shown.grams) }

    private fun WeightDraft.isValidFor(
        record: DogRecord,
        session: Session,
    ) = problems(record.dog.birthDate, today(session)).isEmpty()

    private fun DogRecord.latest(shown: Weight) = weights.find { it.id == shown.id }

    private fun changeWeight(changed: (DogState.Ready, DogRecord) -> Weight?) {
        val ready = state.value as? DogState.Ready ?: return
        val record = ready.shown ?: return
        val change = record.changeWeight(changed(ready, record) ?: return) ?: return
        val dogId = record.dog.id
        val before = change.before
        val canUndo = before == null || before.deleted != change.after.deleted
        val undo = if (canUndo) change.after.copy(deleted = !change.after.deleted) else null
        showUsed(dogId, change.usedBefore, change.usedAfter, undo)
        val ask = change.ask
        val kept = change.confirm
        when {
            ask != null && kept != null -> keptWeight.value = KeptWeight(dogId, kept, ask)
            keptWeight.value?.weight?.id == change.after.id -> keptWeight.value = null
        }
        store { dogs.change(ready.session, dogId, change) }
    }

    private fun showUsed(
        dogId: String,
        before: Weight?,
        after: Weight?,
        undo: Weight?,
    ) {
        val changed = before?.id != after?.id || before?.grams != after?.grams
        lastNotice.value = DogNotice(dogId, before, after, undo).takeIf { changed || undo != null }
    }

    override fun keepAdultWeight() {
        val ready = state.value as? DogState.Ready ?: return
        val record = ready.shown ?: return
        val same = record.adultWeight ?: return
        store { dogs.addSetting(ready.session, record.dog.id, same) }
    }

    override fun closeNotice() {
        lastNotice.value = null
    }

    override fun closeKept() {
        keptWeight.value = null
    }

    /** Never waits for the server, which may be out of reach. What was stored shows in [state] at once. */
    private fun store(write: suspend () -> Unit) {
        lastChangeRefused.value = false
        viewModelScope.launch {
            try {
                write()
            } catch (_: RefusedException) {
                lastNotice.value = null
                keptWeight.value = null
                lastChangeRefused.value = true
            }
        }
    }

    companion object {
        private const val STOP_AFTER_MILLIS = 5_000L
        private val DAY_CHECK = 30.seconds

        val Factory =
            viewModelFactory {
                initializer {
                    val app = this[APPLICATION_KEY] as LogreApplication
                    DogViewModel(app.sessions, app.dogs, app.clock)
                }
            }
    }
}
