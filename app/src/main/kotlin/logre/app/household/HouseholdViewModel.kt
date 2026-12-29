package logre.app.household

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import logre.app.R
import logre.app.data.AccessLostException
import logre.app.data.Contacts
import logre.app.data.Member
import logre.app.data.MemberRepository
import logre.app.data.NewInvite
import logre.app.data.NoConnectionException
import logre.app.data.Observed
import logre.app.data.PageRead
import logre.app.data.RefusedException
import logre.app.data.Session
import logre.app.data.Sessions
import logre.app.data.StorageException
import logre.app.data.contact
import logre.app.ui.savedValue
import logre.domain.contact.Contact
import logre.domain.contact.LastContact
import java.io.Serializable
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Duration.Companion.seconds

sealed interface HouseholdState {
    data object Loading : HouseholdState

    data object CannotStart : HouseholdState

    data object AccessLost : HouseholdState

    data object NoStorage : HouseholdState

    data class Ready(
        val session: Session,
        /** Null while only a part of the household is on this phone. */
        val me: Member?,
        val others: List<Member>,
        /** Their names stay in the history. */
        val removed: List<Member>,
        /** Made on this phone, not used and not expired. */
        val invite: NewInvite?,
        /** Who used the invite. */
        val joined: Member?,
        val sent: Boolean,
        val contact: Contact,
        val today: LocalDate,
        /** Somebody may be missing, because this version of the app can't read them. */
        val incomplete: Boolean,
    ) : HouseholdState {
        val current: Boolean get() = contact == Contact.UpToDate
        val zone: ZoneId get() = session.timeZone
    }
}

/** Asked before somebody loses access. */
data class Removal(
    val uid: String,
    val name: String,
    /** The same person gets an invite for another phone. */
    val replacesPhone: Boolean,
) : Serializable

interface HouseholdActions {
    fun tryAgain()

    fun rename(name: String)

    fun makeInvite()

    fun closeInvite()

    fun ask(
        member: Member,
        replacesPhone: Boolean,
    )

    /** The answer to a [Removal]. */
    fun answer(isSure: Boolean)
}

@OptIn(ExperimentalCoroutinesApi::class)
class HouseholdViewModel(
    private val sessions: Sessions,
    private val members: MemberRepository,
    private val contacts: Contacts,
    private val clock: Clock,
    saved: SavedStateHandle,
) : ViewModel(),
    HouseholdActions {
    private val attempts = MutableStateFlow(0)
    private val newInvite = MutableStateFlow<NewInvite?>(null)
    private val working = MutableStateFlow(false)
    private val lastProblem = MutableStateFlow<Int?>(null)
    private val openRemoval = saved.savedValue<Removal>("removal")

    val isWorking: StateFlow<Boolean> = working.asStateFlow()

    /** A text that explains why the last thing failed. */
    val problem: StateFlow<Int?> = lastProblem.asStateFlow()
    val removal: StateFlow<Removal?> = openRemoval.flow

    val state: StateFlow<HouseholdState> =
        attempts
            .flatMapLatest { observe() }
            .stateIn(viewModelScope, contacts.whileWatched(), HouseholdState.Loading)

    private fun observe(): Flow<HouseholdState> =
        flow {
            val before = state.value as? HouseholdState.Ready
            if (before == null) emit(HouseholdState.Loading)
            val read = { page: HouseholdState.Ready -> PageRead(dogId = null, page.current) }
            emitAll(
                contacts
                    .open(sessions, before, HouseholdState.Ready::session, read, keeps = false, ::observe)
                    .map { (page, contact) -> page.copy(contact = contact.known()) },
            )
        }.catch {
            when (it) {
                is NoConnectionException -> emit(HouseholdState.CannotStart)
                is AccessLostException -> emit(HouseholdState.AccessLost)
                is StorageException -> emit(HouseholdState.NoStorage)
                else -> throw it
            }
        }

    private fun observe(session: Session): Flow<HouseholdState.Ready> =
        combine(members.observe(session), newInvite, times()) { read, made, now -> ready(session, read, made, now) }

    /** The time is only stored for each dog. So this page never knows that there hasn't been any contact. */
    private fun Contact.known(): Contact =
        when (this) {
            Contact.UpToDate -> this
            is Contact.Checking -> if (last == LastContact.Never) copy(last = LastContact.Unknown) else this
            is Contact.NotUpToDate -> if (last == LastContact.Never) copy(last = LastContact.Unknown) else this
        }

    private fun times(): Flow<Instant> =
        flow {
            while (true) {
                emit(clock.instant())
                delay(TICK)
            }
        }

    private fun ready(
        session: Session,
        read: Observed<List<Member>>,
        made: NewInvite?,
        now: Instant,
    ): HouseholdState.Ready {
        val (active, removed) = read.value.sortedBy { it.joinedAt }.partition { it.isActive }
        val (me, others) = active.partition { it.uid == session.uid }
        val joined = others.find { made != null && it.invite == made.code }
        return HouseholdState.Ready(
            session = session,
            me = me.singleOrNull(),
            others = others,
            removed = removed,
            invite = made.takeIf { joined == null && made != null && made.expiresAt > now },
            joined = joined,
            sent = read.sent,
            contact = contact(read.current),
            today = now.atZone(session.timeZone).toLocalDate(),
            incomplete = read.incomplete,
        )
    }

    override fun tryAgain() {
        attempts.value++
    }

    override fun rename(name: String) =
        online(R.string.household_no_connection) { session -> members.rename(session, name) }

    override fun makeInvite() =
        online(R.string.household_no_connection) { session ->
            newInvite.value = members.invite(session)
        }

    override fun closeInvite() {
        newInvite.value = null
    }

    override fun ask(
        member: Member,
        replacesPhone: Boolean,
    ) {
        openRemoval.value = Removal(member.uid, member.name, replacesPhone)
    }

    override fun answer(isSure: Boolean) {
        val removal = openRemoval.value ?: return
        openRemoval.value = null
        if (!isSure) return
        val noConnection =
            if (removal.replacesPhone) R.string.replace_no_connection else R.string.household_no_connection
        online(noConnection) { session ->
            if (removal.replacesPhone) {
                newInvite.value = members.invite(session, replacing = removal.uid)
            } else {
                members.remove(session, removal.uid)
            }
        }
    }

    /** One at a time, and only with a connection. The rest of the screen can be used meanwhile. */
    private fun online(
        @StringRes noConnection: Int,
        block: suspend (Session) -> Unit,
    ) {
        val session = (state.value as? HouseholdState.Ready)?.session ?: return
        if (working.value) return
        working.value = true
        lastProblem.value = null
        viewModelScope.launch {
            try {
                block(session)
            } catch (_: NoConnectionException) {
                lastProblem.value = noConnection
            } catch (_: RefusedException) {
                lastProblem.value = R.string.household_refused
            } finally {
                working.value = false
            }
        }
    }

    companion object {
        private val TICK = 30.seconds
    }
}
