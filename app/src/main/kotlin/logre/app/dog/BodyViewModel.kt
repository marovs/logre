package logre.app.dog

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
import logre.app.data.BodyCheckRepository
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
import logre.domain.dog.BodyCheck
import logre.domain.dog.BodyCheckDraft
import logre.domain.dog.BodyChecks
import logre.domain.dog.DogRecord
import logre.domain.dog.measuredAt
import logre.domain.dog.problems
import logre.domain.dog.sorted
import java.io.Serializable
import java.time.Clock
import java.time.LocalDate

sealed interface BodyState {
    data object Loading : BodyState

    data object CannotStart : BodyState

    data object AccessLost : BodyState

    data object NoStorage : BodyState

    data class Ready(
        val session: Session,
        /** Null while it is being read. */
        val record: DogRecord?,
        /** Null while they are being read, and when they can't be, which [incomplete] tells. */
        val checks: BodyChecks?,
        val today: LocalDate,
        val sent: Boolean,
        val contact: Contact,
        /** This version of the app can't read some of the body checks, or the server refuses them. */
        val incomplete: Boolean = false,
        /** With what has been saved here but isn't stored yet. Only for what is saved. */
        val expected: List<BodyCheck>? = null,
    ) : BodyState {
        val current: Boolean get() = contact == Contact.UpToDate

        /** The form's dog, once it is known that the form hasn't been saved already. */
        fun recordFor(form: BodyForm): DogRecord? = record?.takeIf { it.dog.id == form.dogId && expected != null }
    }
}

data class BodyForm(
    val session: Session,
    val dogId: String,
    val openedOn: LocalDate,
    /** Becomes the ID of the body check, so that the same form can't add two. */
    val id: String,
) : Serializable

interface BodyActions {
    fun tryAgain()

    fun open(dogId: String)

    fun setDeleted(
        dogId: String,
        check: BodyCheck,
        deleted: Boolean,
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
class BodyViewModel(
    private val sessions: Sessions,
    private val dogs: DogRepository,
    private val checks: BodyCheckRepository,
    private val contacts: Contacts,
    private val clock: Clock,
    saved: SavedStateHandle,
) : ViewModel(),
    BodyActions {
    private val attempts = MutableStateFlow(0)
    private val selected = saved.getMutableStateFlow<String?>("dog", null)
    private val openForm = saved.savedValue<BodyForm>("form")

    val form: StateFlow<BodyForm?> = openForm.flow

    val state: StateFlow<BodyState> =
        attempts
            .flatMapLatest { observe() }
            .stateIn(viewModelScope, contacts.whileWatched(), BodyState.Loading)

    private fun observe(): Flow<BodyState> =
        flow {
            val before = state.value as? BodyState.Ready
            if (before == null) emit(BodyState.Loading)
            val read = { page: BodyState.Ready -> PageRead(page.record?.run { dog.id }, page.current) }
            emitAll(
                contacts
                    .open(sessions, before, BodyState.Ready::session, read, keeps = false, ::observe)
                    .map { (page, contact) -> page.copy(contact = contact) },
            )
        }.catch {
            when (it) {
                is NoConnectionException -> emit(BodyState.CannotStart)
                is AccessLostException -> emit(BodyState.AccessLost)
                is StorageException -> emit(BodyState.NoStorage)
                else -> throw it
            }
        }

    private fun observe(session: Session): Flow<BodyState.Ready> {
        val list = dogs.observeDogs(session)
        val dog =
            list.shown(selected).flatMapLatest { dog ->
                if (dog == null) {
                    flowOf(null)
                } else {
                    combine(dogs.observeRecord(session, dog), checks.observe(session, dog.id), ::Pair)
                }
            }
        return combine(list, dog, clock.days(session)) { all, read, today ->
            val (record, checks) = read ?: (null to null)
            BodyState.Ready(
                session = session,
                record = record?.value,
                checks = checks?.value?.sorted(clock.instant()),
                today = today,
                sent = record?.sent != false && checks?.sent != false,
                contact =
                    contact(all.current && (record?.current ?: all.value.isEmpty()) && checks?.current != false),
                incomplete = checks?.incomplete == true,
                expected = checks?.expected,
            )
        }.onEach { ready -> closeIfAdded(ready.expected.orEmpty()) }
    }

    /** The form comes back after it was saved, if the app was ended before Android noted that it was closed. */
    private fun closeIfAdded(checks: List<BodyCheck>) {
        val form = openForm.value ?: return
        if (checks.any { it.id == form.id }) closeForm()
    }

    override fun tryAgain() {
        attempts.value++
    }

    fun select(dogId: String) {
        if (selected.value != dogId) closeForm()
        selected.value = dogId
    }

    override fun open(dogId: String) {
        val ready = state.value as? BodyState.Ready ?: return
        if (ready.record?.dog?.id != dogId) return
        openForm.value = BodyForm(ready.session, dogId, clock.today(ready.session), checks.newId())
    }

    fun closeForm() {
        openForm.value = null
    }

    fun save(draft: BodyCheckDraft) {
        val form = openForm.value ?: return
        val record = (state.value as? BodyState.Ready)?.recordFor(form) ?: return
        val score = draft.score ?: return
        if (draft.problems(record.dog.birthDate, clock.today(form.session)).isNotEmpty()) return
        val now = clock.instant()
        val check =
            BodyCheck(
                id = form.id,
                score = score,
                checkedAt = measuredAt(draft.date, now, form.session.timeZone),
                note = draft.entered.note.ifEmpty { null },
                createdAt = now,
            )
        store { checks.add(form.session, form.dogId, check) }
        closeForm()
    }

    override fun setDeleted(
        dogId: String,
        check: BodyCheck,
        deleted: Boolean,
    ) {
        val ready = state.value as? BodyState.Ready ?: return
        if (ready.record?.dog?.id != dogId) return
        val expected = ready.expected?.find { it.id == check.id } ?: return
        if (expected.deleted == deleted) return
        store { checks.setDeleted(ready.session, dogId, check, deleted) }
    }

    /** Never waits for the server. The bar for what wasn't saved tells when it fails, also when it couldn't be noted. */
    private fun store(write: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                write()
            } catch (_: NotNotedException) {
            } catch (_: RefusedException) {
            }
        }
    }
}
