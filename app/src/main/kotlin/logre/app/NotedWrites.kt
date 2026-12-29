package logre.app

import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.ABORTED
import com.google.firebase.firestore.FirebaseFirestoreException.Code.CANCELLED
import com.google.firebase.firestore.FirebaseFirestoreException.Code.DEADLINE_EXCEEDED
import com.google.firebase.firestore.FirebaseFirestoreException.Code.INTERNAL
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED
import com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED
import com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAVAILABLE
import com.google.firebase.firestore.FirebaseFirestoreException.Code.UNKNOWN
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import logre.domain.NotedWrite
import logre.domain.RemovedFrom
import logre.domain.ToldLog
import logre.domain.UnsavedLog
import logre.domain.UnsavedLogs
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** What a screen needs to tell about logs that did not arrive. */
data class Unsaved(
    val logs: List<ToldLog> = emptyList(),
    /** The phone can't read its own list, so nobody knows whether something was lost. */
    val isUnreadable: Boolean = false,
)

interface LogKeeper {
    fun observe(): Flow<Unsaved>

    fun tryAgain(id: String)

    fun forget(id: String)
}

/**
 * The only way to write what a person has logged or changed. Each write is noted on the phone first, and the note stays
 * until the document has been read back from the server.
 */
class NotedWrites(
    private val auth: FirebaseAuth,
    private val firestore: FirebaseFirestore,
    private val saved: SavedLogs,
    private val localCopy: LocalCopy,
    private val clock: Clock,
    /** Makes sure that [confirm] runs later, also if the app is closed. */
    private val confirmLater: () -> Unit,
) : LogKeeper,
    HouseholdAccess {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Held from a log is noted until Firestore has it in its queue. */
    private val writing = Mutex()
    private val checking = Mutex()

    /** Counted from the tap, because it takes a moment before a log is noted. */
    private val underway = MutableStateFlow(0)

    /** Returns once the server has answered. Goes on if the caller stops waiting. */
    suspend fun write(
        session: Session,
        fill: Writes.() -> Unit,
    ) {
        underway.update { it + 1 }
        scope
            .async {
                try {
                    noteAndSend(session, fill)
                } finally {
                    underway.update { it - 1 }
                }
            }.await()
    }

    private suspend fun noteAndSend(
        session: Session,
        fill: Writes.() -> Unit,
    ) {
        val (log, sent) =
            writing.withLock {
                val log = noteFor(session, Writes().apply(fill).all)
                try {
                    saved.change { it.noted(log) }
                } catch (e: IOException) {
                    throw NotNotedException(e)
                }
                confirmLater()
                log to send(log)
            }
        try {
            sent.await()
        } catch (e: FirebaseException) {
            update { it.with(log.id, UnsavedLog.State.LOST) }
            if (e.code == PERMISSION_DENIED) isRemoved(session)
            throw RefusedException(e)
        }
        checkSent()
    }

    private suspend fun noteFor(
        session: Session,
        writes: List<NotedWrite>,
    ): UnsavedLog {
        val noted =
            writes.map { write ->
                val document = firestore.document(write.path)
                val before = if (write.kind == NotedWrite.Kind.NEW) null else document.known()
                val seen = write.copy(before = before)
                seen.copy(beside = seen.beside(Source.CACHE, writes))
            }
        return UnsavedLog(
            id = UUID.randomUUID().toString(),
            uid = session.uid,
            householdId = session.householdId,
            at = clock.instant(),
            householdZone = session.timeZone,
            writes = noted,
            dogName = dogName(noted),
        )
    }

    private suspend fun dogName(writes: List<NotedWrite>): String? {
        val path =
            writes
                .first()
                .path
                .split("/")
                .take(4)
        if (path[2] != "dogs") return null
        val dog = path.joinToString("/")
        val stored = writes.find { it.path == dog }?.after ?: firestore.document(dog).known()
        return stored?.get("name") as? String
    }

    private suspend fun DocumentReference.known(): Map<String, Any?>? =
        try {
            get(Source.CACHE).await().plain()
        } catch (_: FirebaseFirestoreException) {
            null
        }

    /** Without the documents in [together], which are compared field by field when they are written. */
    private suspend fun NotedWrite.beside(
        source: Source,
        together: List<NotedWrite>,
    ): Map<String, Instant>? {
        val kind = settingKind
        if (!isJudgedWithWeights && kind == null) return null
        val dog = checkNotNull(firestore.document(path).parent.parent)

        suspend fun all(collection: String) =
            dog
                .collection(collection)
                .get(source)
                .await()
                .documents
                .associate { it.reference.path to it.plain().orEmpty() }
        val weights = if (isJudgedWithWeights) all("weights") else emptyMap()
        val settings = if (kind != null) all("settings").filterValues { it["kind"] == kind } else emptyMap()
        return (weights + settings - together.map { it.path }.toSet())
            .mapValues { (_, stored) -> stored["updatedAt"] as? Instant ?: Instant.EPOCH }
    }

    private fun send(log: UnsavedLog): Task<Void> {
        val batch = firestore.batch()
        for (write in log.writes) {
            val document = firestore.document(write.path)
            if (write.kind == NotedWrite.Kind.CHANGE) {
                val (field, value, more) = write.forUpdate()
                batch.update(document, field, value, *more)
            } else {
                batch.set(document, write.forSet(), write.setOptions())
            }
        }
        return batch.commit()
    }

    override fun observe(): Flow<Unsaved> =
        combine(saved.observe(), signedIn()) { logs, uid ->
            if (logs == null) Unsaved(isUnreadable = true) else Unsaved(logs.told(uid))
        }

    private fun signedIn(): Flow<String?> =
        callbackFlow {
            val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser?.uid) }
            auth.addAuthStateListener(listener)
            awaitClose { auth.removeAuthStateListener(listener) }
        }.distinctUntilChanged()

    override fun tryAgain(id: String) {
        scope.launch {
            update { it.again(id, clock.instant()) }
            confirmLater()
            confirm()
        }
    }

    override fun forget(id: String) {
        scope.launch { update { it.without(id) } }
    }

    /** What isn't noted now is found out again later. */
    private suspend fun update(change: (UnsavedLogs) -> UnsavedLogs) {
        try {
            saved.change(change)
        } catch (_: IOException) {
        }
    }

    /** When the app is opened, because it may have been closed before anybody knew how the last logs went. */
    fun resume() {
        scope.launch {
            if (saved.now()?.hasWaiting != false) {
                confirmLater()
                confirm()
            }
        }
    }

    /**
     * Whether everything has been settled. A log is only confirmed by reading it back, because
     * [FirebaseFirestore.waitForPendingWrites] also succeeds when the server has refused it.
     */
    suspend fun confirm(): Boolean {
        val uid = auth.currentUser?.uid ?: return true
        if (isSettled(uid)) return true
        try {
            firestore.waitForPendingWrites().await()
        } catch (_: FirebaseException) {
            return false
        }
        checkSent()
        sendAgain()
        return isSettled(uid)
    }

    private suspend fun isSettled(uid: String): Boolean =
        saved.now()?.logs?.none { it.isWaiting && it.uid == uid } ?: false

    /** What Firestore has in its queue, or has had. */
    private suspend fun waiting(state: UnsavedLog.State): List<UnsavedLog> {
        val uid = auth.currentUser?.uid
        return writing
            .withLock { saved.now() }
            ?.logs
            .orEmpty()
            .filter { it.state == state && it.uid == uid }
    }

    private suspend fun checkSent() =
        checking.withLock {
            for (log in waiting(UnsavedLog.State.SENT)) {
                settle(log) {
                    val stored = log.onServer() ?: return@settle null
                    if (log.isIn(stored)) Outcome.Saved else Outcome.Not(UnsavedLog.State.LOST)
                }
            }
        }

    private suspend fun sendAgain() =
        checking.withLock {
            for (log in waiting(UnsavedLog.State.AGAIN)) {
                settle(log) {
                    val stored = log.onServer() ?: return@settle null
                    when {
                        log.isProvenBy(stored) -> Outcome.Saved
                        !log.isBesideTheSame() -> Outcome.Not(UnsavedLog.State.OVERTAKEN)
                        else -> writeUnlessOvertaken(log)
                    }
                }
            }
        }

    private sealed interface Outcome {
        data object Saved : Outcome

        data class Not(
            val state: UnsavedLog.State,
        ) : Outcome
    }

    /** Leaves the log as it is when the server can't be reached, or says no without this phone having been removed. */
    private suspend fun settle(
        log: UnsavedLog,
        outcome: suspend () -> Outcome?,
    ) {
        val settled =
            try {
                outcome()
            } catch (e: FirebaseException) {
                if (e.code == PERMISSION_DENIED) isRemoved(log.uid, log.householdId)
                null
            }
        when (settled) {
            null -> Unit
            Outcome.Saved -> update { it.without(log.id) }
            is Outcome.Not -> update { it.with(log.id, settled.state) }
        }
    }

    /** Null while Firestore still has something to send to one of the documents. */
    private suspend fun UnsavedLog.onServer(): Map<String, Map<String, Any?>?>? {
        val documents = writes.map { firestore.document(it.path).get(Source.SERVER).await() }
        if (documents.any { it.metadata.hasPendingWrites() || it.metadata.isFromCache }) return null
        return documents.associate { it.reference.path to it.plain() }
    }

    private suspend fun UnsavedLog.isBesideTheSame(): Boolean =
        writes.all { it.beside == null || it.beside(Source.SERVER, writes) == it.beside }

    private suspend fun writeUnlessOvertaken(log: UnsavedLog): Outcome? =
        try {
            firestore
                .runTransaction { transaction ->
                    val stored =
                        log.writes.associate {
                            it.path to
                                transaction
                                    .get(
                                        firestore.document(it.path),
                                    ).plain()
                        }
                    when {
                        log.isProvenBy(stored) -> Outcome.Saved
                        !log.canBeWrittenOver(stored) -> Outcome.Not(UnsavedLog.State.OVERTAKEN)
                        else -> {
                            for (write in log.writes) {
                                val document = firestore.document(write.path)
                                if (write.kind == NotedWrite.Kind.CHANGE) {
                                    val (field, value, more) = write.forUpdate()
                                    transaction.update(document, field, value, *more)
                                } else {
                                    transaction.set(document, write.forSet(), write.setOptions())
                                }
                            }
                            Outcome.Saved
                        }
                    }
                }.await()
        } catch (e: FirebaseFirestoreException) {
            if (e.code in PASSING || isRemoved(log.uid, log.householdId)) null else Outcome.Not(UnsavedLog.State.LOST)
        }

    override fun observeLoss(): Flow<LostAccess?> =
        saved.observe().filterNotNull().map { logs ->
            logs.removedFrom?.let { from ->
                LostAccess(from, logs.told(from.uid).filter { it.reason == ToldLog.Reason.REMOVED }.map { it.log })
            }
        }

    override suspend fun isRemoved(session: Session): Boolean = isRemoved(session.uid, session.householdId)

    /** A removed member may still read their own record. Everything but that record leaves things as they were. */
    private suspend fun isRemoved(
        uid: String,
        householdId: String,
    ): Boolean {
        val from = RemovedFrom(uid, householdId)
        val status = if (auth.currentUser?.uid == uid) statusOnServer(from) else null
        when (status) {
            "removed" -> {
                val known = saved.now() ?: return false
                if (known.removedFrom != from && !localCopy.clearOnNextStart()) return false
                val refused = known.logs.filter { it.uid == uid && it.householdId == householdId }
                update { it.removed(from, refused.map { log -> log.id }.toSet()) }
            }
            "active" ->
                if (saved.now()?.removedFrom == from) {
                    localCopy.keep()
                    update { it.copy(removedFrom = null) }
                }
        }
        return saved.now()?.removedFrom == from
    }

    private suspend fun statusOnServer(from: RemovedFrom): String? =
        try {
            val member =
                firestore.document("households/${from.householdId}/members/${from.uid}").get(Source.SERVER).await()
            member.getString("status").takeUnless { member.metadata.isFromCache || member.metadata.hasPendingWrites() }
        } catch (_: FirebaseException) {
            null
        }

    /** [Observed.sent] once every log has been confirmed. */
    internal fun <T> Flow<Observed<T>>.untilConfirmed(session: Session): Flow<Observed<T>> {
        val isWaiting =
            combine(saved.observe(), underway) { logs, count ->
                count > 0 || logs?.isWaitingFor(session.uid, session.householdId) != false
            }.distinctUntilChanged()
        return combine(this, isWaiting) { read, waits -> if (waits) read.copy(sent = false) else read }.catch {
            if (it is AccessLostException) scope.launch { isRemoved(session) }
            throw it
        }
    }
}

private val FirebaseException.code get() = (this as? FirebaseFirestoreException)?.code

/** Worth another try without anybody asking for it. */
private val PASSING =
    setOf(ABORTED, CANCELLED, DEADLINE_EXCEEDED, INTERNAL, RESOURCE_EXHAUSTED, UNAUTHENTICATED, UNAVAILABLE, UNKNOWN)

private fun DocumentSnapshot.plain(): Map<String, Any?>? = data?.mapValues { (_, value) -> value.plain() }
