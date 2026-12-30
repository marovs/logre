package logre.app.dog

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import logre.app.data.Contacts
import logre.app.data.DogRepository
import logre.app.data.Observed
import logre.app.data.PageRead
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.data.asStates
import logre.app.data.contact
import logre.app.data.days
import logre.app.data.isAnsweredWith
import logre.app.data.shown
import logre.app.data.store
import logre.app.data.today
import logre.app.ui.savedValue
import logre.domain.contact.Contact
import logre.domain.contact.PageState
import logre.domain.dog.AdultWeightQuestion
import logre.domain.dog.Dog
import logre.domain.dog.DogDraft
import logre.domain.dog.DogRecord
import logre.domain.dog.Versioned
import logre.domain.dog.Weight
import logre.domain.dog.WeightChange
import logre.domain.dog.WeightDraft
import logre.domain.dog.WeightOutcome
import logre.domain.dog.WeightQuestion
import logre.domain.dog.adultWeightQuestions
import logre.domain.dog.answer
import logre.domain.dog.asItCame
import logre.domain.dog.basis
import logre.domain.dog.changeDog
import logre.domain.dog.changeWeight
import logre.domain.dog.check
import logre.domain.dog.corrected
import logre.domain.dog.decided
import logre.domain.dog.isAnswered
import logre.domain.dog.measuredAt
import logre.domain.dog.parseWeight
import logre.domain.dog.problems
import logre.domain.dog.saysTheSameAs
import logre.domain.dog.wouldReplaceUnseen
import logre.domain.food.PlanChange
import logre.domain.food.Undoable
import logre.domain.food.isUndone
import logre.domain.food.undo
import logre.domain.food.undoable
import java.io.Serializable
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

data class DogPage(
    val session: Session,
    val dogs: List<Dog>,
    /** Null without dogs, and for a moment while one is being read. */
    val shown: DogRecord?,
    val adultWeightQuestions: Set<AdultWeightQuestion>,
    val today: LocalDate,
    val sent: Boolean,
    val contact: Contact,
    val incomplete: Boolean,
    /** [shown] with what has been saved here but isn't stored yet. Only for forms and what is saved. */
    val expected: DogRecord? = shown,
    val under: Set<Versioned> = emptySet(),
    /** New dogs that have been saved here but aren't stored yet. */
    val coming: List<Dog> = emptyList(),
    val undoable: Undoable = Undoable(),
) {
    val current: Boolean get() = contact == Contact.UpToDate

    /** Null when they are there. Only [MissingSettings.NOT_STORED] may be mended by editing the dog. */
    val missingSettings: MissingSettings?
        get() =
            when {
                shown == null || shown.review != null -> null
                incomplete -> MissingSettings.UNREADABLE
                !current -> MissingSettings.NOT_ON_THIS_PHONE
                else -> MissingSettings.NOT_STORED
            }
}

enum class MissingSettings { UNREADABLE, NOT_ON_THIS_PHONE, NOT_STORED }

/** What the last change on this phone led to. */
data class DogNotice(
    val dogId: String,
    val usedBefore: Weight?,
    val usedAfter: Weight?,
    /** The weight that was logged, deleted or restored. */
    val saved: Weight? = null,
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
    /** Opened to answer whether the adult weight is still right. */
    val reviewsAdultWeight: Boolean = false,
    /** The newest that the person has been told about. */
    val seen: DogRecord? = before,
    /** What this person's own changes were built on, and are back at if they are never stored. */
    val under: Set<Versioned> = emptySet(),
    /** Becomes the ID of a new dog, so that the same form can't add two. */
    val id: String = UUID.randomUUID().toString(),
) : Serializable {
    /** The person has pressed save once, and been told what has changed. */
    val isWarned: Boolean get() = seen?.basis != before?.basis

    /** What the typed values are compared with. */
    fun comparedWith(now: DogRecord?): DogRecord? =
        if (now == null) before else before?.asItCame(now, under, session.uid)
}

/** A weight that is being corrected. */
data class WeightForm(
    val session: Session,
    val today: LocalDate,
    val dogId: String,
    val dogName: String,
    /** What the person was shown when they opened it. It only tells what they changed. */
    val before: Weight,
    /** What this person's own changes were built on, and are back at if they are never stored. */
    val under: Set<Versioned> = emptySet(),
    /** The newest that the person has been told about. */
    val seen: Weight = before,
) : Serializable {
    val zone: ZoneId get() = session.timeZone

    /** The person has pressed save once, and been told what has changed. */
    val isWarned: Boolean get() = !seen.saysTheSameAs(before, zone)
}

/** Null when nobody can tell what a change of it would lead to. */
internal fun DogRecord.weightToCorrect(id: String): Weight? = if (review == null) null else weights.find { it.id == id }

/** A change names the dog it was made for, and is not saved if another dog is shown by then. */
interface DogActions {
    fun tryAgain()

    fun select(dogId: String)

    fun startAdding()

    fun startEditing(
        dogId: String,
        reviewsAdultWeight: Boolean,
    )

    /** [weightId] is chosen when the dialog opens, so that the same dialog can't add two. */
    fun log(
        dogId: String,
        weightId: String,
        draft: WeightDraft,
    )

    fun startCorrecting(
        dogId: String,
        weightId: String,
    )

    fun setDeleted(
        dogId: String,
        shown: Weight,
        deleted: Boolean,
    )

    fun decide(
        dogId: String,
        shown: Weight,
        use: Boolean,
    )

    fun answer(
        dogId: String,
        question: WeightQuestion,
        use: Boolean,
    )

    fun undo(
        dogId: String,
        change: PlanChange.ByWeight,
    )

    fun keepAdultWeight(dogId: String)

    fun closeNotice()

    fun closeKept()
}

@OptIn(ExperimentalCoroutinesApi::class)
class DogViewModel(
    private val sessions: Sessions,
    private val dogs: DogRepository,
    private val contacts: Contacts,
    private val clock: Clock,
    saved: SavedStateHandle,
) : ViewModel(),
    DogActions {
    private val attempts = MutableStateFlow(0)
    private val selected = saved.getMutableStateFlow<String?>("dog", null)
    private val lastChangeRefused = MutableStateFlow(false)
    private val lastNotice = MutableStateFlow<DogNotice?>(null)
    private val keptWeight = MutableStateFlow<KeptWeight?>(null)
    private val openForm = saved.savedValue<DogForm>("form")
    private val openWeight = saved.savedValue<WeightForm>("weight")

    val refused: StateFlow<Boolean> = lastChangeRefused.asStateFlow()
    val notice: StateFlow<DogNotice?> = lastNotice.asStateFlow()
    val kept: StateFlow<KeptWeight?> = keptWeight.asStateFlow()
    val form: StateFlow<DogForm?> = openForm.flow
    val weightForm: StateFlow<WeightForm?> = openWeight.flow

    val state: StateFlow<PageState<DogPage>> =
        attempts
            .flatMapLatest { observe() }
            .stateIn(viewModelScope, contacts.whileWatched(), PageState.Loading)

    init {
        openForm.value = openForm.value?.let { it.copy(today = clock.today(it.session)) }
        openWeight.value = openWeight.value?.let { it.copy(today = clock.today(it.session)) }
    }

    private fun observe(): Flow<PageState<DogPage>> {
        val before = state.value.ready
        val read = { page: DogPage -> PageRead(page.shown?.run { dog.id }, page.current) }
        return contacts
            .open(sessions, before, DogPage::session, read, keeps = false, ::observe)
            .map { (page, contact) -> page.copy(contact = contact) }
            .asStates(before)
    }

    private fun observe(session: Session): Flow<DogPage> {
        val list = dogs.observeDogs(session).onEach { closeIfAdded(it.expected) }
        val record =
            list.shown(selected).flatMapLatest { dog ->
                if (dog == null) flowOf(null) else dogs.observeRecord(session, dog)
            }
        return combine(list, record, clock.days(session)) { read, shown, today -> ready(session, read, shown, today) }
    }

    private fun ready(
        session: Session,
        list: Observed<List<Dog>>,
        record: Observed<DogRecord>?,
        today: LocalDate,
    ) = DogPage(
        session = session,
        dogs = list.value,
        shown = record?.value,
        adultWeightQuestions = record?.value?.adultWeightQuestions(clock).orEmpty(),
        today = today,
        sent = list.sent && record?.sent != false,
        contact = contact(list.isAnsweredWith(record)),
        incomplete = list.incomplete || record?.incomplete == true,
        expected = record?.expected,
        under = record?.under.orEmpty(),
        coming = list.expected.filterNot { dog -> list.value.any { it.id == dog.id } },
        undoable = record?.value?.undoable(today, clock.instant()) ?: Undoable(),
    )

    /** The form comes back after it was saved, if the app was ended before Android noted that it was closed. */
    private fun closeIfAdded(all: List<Dog>) {
        val form = openForm.value ?: return
        if (form.before != null || all.none { it.id == form.id }) return
        selected.value = form.id
        closeForm()
    }

    override fun tryAgain() {
        attempts.value++
    }

    val selectedId: String? get() = selected.value

    override fun select(dogId: String) {
        selected.value = dogId
    }

    override fun startAdding() {
        val session = state.value.ready?.session ?: return
        lastChangeRefused.value = false
        openForm.value = DogForm(session, clock.today(session), before = null, id = dogs.newId())
    }

    override fun startEditing(
        dogId: String,
        reviewsAdultWeight: Boolean,
    ) {
        val (ready, record) = shown(dogId) ?: return
        lastChangeRefused.value = false
        openForm.value =
            DogForm(
                session = ready.session,
                today = clock.today(ready.session),
                before = record,
                reviewsAdultWeight = reviewsAdultWeight,
                under = ready.under,
            )
    }

    private fun shown(dogId: String): Pair<DogPage, DogRecord>? {
        val ready = state.value.ready
        val record = ready?.expected?.takeIf { it.dog.id == dogId }
        return if (record == null) null else ready to record
    }

    fun closeForm() {
        openForm.value = null
    }

    /** A new dog also needs its first [weight], and that the dogs have been read, because it may be one of them. */
    fun save(
        draft: DogDraft,
        weight: WeightDraft?,
    ) {
        val form = openForm.value ?: return
        val today = clock.today(form.session)
        val now = form.before?.let { shown(it.dog.id)?.second ?: return }
        val before = form.comparedWith(now)
        val checked = draft.check(today, before) ?: return
        if (before != null && now != null) {
            val seen = form.seen ?: before
            if (before.wouldReplaceUnseen(checked, form.reviewsAdultWeight, seen.basis, now.basis)) {
                openForm.value = form.copy(seen = now)
                return
            }
            val change = before.changeDog(checked, form.reviewsAdultWeight, now)
            showUsed(change.after.id, change.usedBefore, change.usedAfter, saved = null)
            store { dogs.change(form.session, change) }
        } else {
            if (state.value.ready == null) return
            if (weight == null || weight.problems(checked.birthDate, today).isNotEmpty()) return
            val dog =
                Dog(
                    id = form.id,
                    name = checked.name,
                    birthDate = checked.birthDate,
                    sex = checked.sex,
                    breed = checked.breed,
                    createdAt = clock.instant(),
                )
            val first = newWeight(form.session, dogs.newId(), weight) ?: return
            selected.value = dog.id
            store { dogs.add(form.session, dog, listOf(checked.adultWeight, checked.lifeStage), first) }
        }
        closeForm()
    }

    private fun newWeight(
        session: Session,
        id: String,
        draft: WeightDraft,
    ): Weight? {
        val now = clock.instant()
        return Weight(
            id = id,
            grams = parseWeight(draft.kilos) ?: return null,
            measuredAt = measuredAt(draft.date, now, session.timeZone),
            createdAt = now,
        )
    }

    override fun log(
        dogId: String,
        weightId: String,
        draft: WeightDraft,
    ) {
        val isLogged =
            shown(dogId)
                ?.second
                ?.weights
                .orEmpty()
                .any { it.id == weightId }
        if (isLogged) return
        changeWeight(dogId) { ready, record ->
            newWeight(ready.session, weightId, draft)?.takeIf { draft.isValidFor(record, ready.session) }
        }
    }

    override fun startCorrecting(
        dogId: String,
        weightId: String,
    ) {
        val (ready, record) = shown(dogId) ?: return
        val weight = record.weightToCorrect(weightId)?.takeUnless { it.deleted } ?: return
        openWeight.value =
            WeightForm(ready.session, clock.today(ready.session), dogId, record.dog.name, weight, ready.under)
    }

    fun closeWeight() {
        openWeight.value = null
    }

    /** The dialog stays open when somebody else has changed the weight. Saving once more stores the correction. */
    fun save(draft: WeightDraft) {
        val form = openWeight.value ?: return
        val (ready, record) = shown(form.dogId) ?: return
        val now = record.weightToCorrect(form.before.id) ?: return
        if (!draft.isValidFor(record, form.session)) return
        if (draft.wouldReplaceUnseen(form.before, form.seen, now, form.zone)) {
            openWeight.value = form.copy(seen = now)
            return
        }
        val after = now.corrected(draft, form.before, form.under, clock.instant(), form.zone) ?: return
        val change = record.changeWeight(after) ?: return
        closeWeight()
        lastChangeRefused.value = false
        store(form.dogId, ready, change, hasSeenIt = form.before.saysTheSameAs(after, form.zone))
    }

    override fun setDeleted(
        dogId: String,
        shown: Weight,
        deleted: Boolean,
    ) = changeWeight(dogId, shown) { _, record -> record.latest(shown)?.copy(deleted = deleted) }

    override fun decide(
        dogId: String,
        shown: Weight,
        use: Boolean,
    ) = changeWeight(dogId, shown) { _, record -> record.latest(shown)?.decided(use, shown.grams) }

    override fun answer(
        dogId: String,
        question: WeightQuestion,
        use: Boolean,
    ) {
        lastChangeRefused.value = false
        val (ready, record) = shown(dogId) ?: return tellNotSaved()
        val stored = ready.shown ?: return tellNotSaved()
        if (record.isAnswered(question, use, ready.session.uid)) return
        store(dogId, ready, record.answer(question, use, stored) ?: return tellNotSaved())
    }

    override fun undo(
        dogId: String,
        change: PlanChange.ByWeight,
    ) {
        lastChangeRefused.value = false
        val (ready, record) = shown(dogId) ?: return tellNotSaved()
        if (record.isUndone(change)) return
        store(dogId, ready, record.undo(change) ?: return tellNotSaved())
    }

    private fun WeightDraft.isValidFor(
        record: DogRecord,
        session: Session,
    ) = problems(record.dog.birthDate, clock.today(session)).isEmpty()

    private fun DogRecord.latest(shown: Weight) = weights.find { it.id == shown.id }

    private fun changeWeight(
        dogId: String,
        seen: Weight? = null,
        changed: (DogPage, DogRecord) -> Weight?,
    ) {
        lastChangeRefused.value = false
        val (ready, record) = shown(dogId) ?: return tellNotSaved()
        val change = changed(ready, record)?.let { record.changeWeight(it) } ?: return tellNotSaved()
        store(dogId, ready, change, hasSeenIt = seen?.saysTheSameAs(change.after, record.householdZone) == true)
    }

    private fun store(
        dogId: String,
        ready: DogPage,
        change: WeightChange,
        hasSeenIt: Boolean = false,
    ) {
        val isOnItsWay = ready.shown?.latest(change.after) != change.after
        val isSecondTap = change.changesNothing && isOnItsWay && !hasSeenIt
        if (isSecondTap) return
        val before = change.before
        val saved = change.after.takeIf { before == null || before.deleted != it.deleted }
        showUsed(dogId, change.usedBefore, change.usedAfter, saved)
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
        saved: Weight?,
    ) {
        val changed = before?.id != after?.id || before?.grams != after?.grams
        lastNotice.value = DogNotice(dogId, before, after, saved).takeIf { changed || saved != null }
    }

    override fun keepAdultWeight(dogId: String) {
        lastChangeRefused.value = false
        val (ready, record) = shown(dogId) ?: return tellNotSaved()
        val same = record.adultWeight ?: return tellNotSaved()
        val isAnswered = record != ready.shown && record.adultWeightQuestions(clock).isEmpty()
        if (isAnswered || same != ready.shown?.adultWeight) return
        store { dogs.addSetting(ready.session, dogId, same) }
    }

    override fun closeNotice() {
        lastNotice.value = null
    }

    override fun closeKept() {
        keptWeight.value = null
    }

    /**
     * That an earlier change wasn't saved is still told, because it may have failed while a form hid the message. What
     * the last change led to isn't true any more when the server has refused it.
     */
    private fun store(write: suspend () -> Unit) = viewModelScope.store(::tellNotSaved, ::closeNotices, write)

    private fun tellNotSaved() {
        closeNotices()
        lastChangeRefused.value = true
    }

    private fun closeNotices() {
        closeNotice()
        closeKept()
    }
}
