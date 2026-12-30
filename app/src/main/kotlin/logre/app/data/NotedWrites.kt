package logre.app.data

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
import kotlinx.coroutines.CoroutineStart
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import logre.domain.dog.FoodMix
import logre.domain.unsaved.NotedWrite
import logre.domain.unsaved.RemovedFrom
import logre.domain.unsaved.ToldLog
import logre.domain.unsaved.UnknownLog
import logre.domain.unsaved.UnsavedLog
import logre.domain.unsaved.UnsavedLogs
import logre.domain.unsaved.mayBuildOn
import java.io.IOException
import java.time.Clock
import java.util.UUID

/** What a screen needs to tell about logs that did not arrive. */
data class Unsaved(
    val logs: List<ToldLog> = emptyList(),
    /** What the phone will never be able to read, and keeps until a person says that it can go. */
    val unknown: List<UnknownLog> = emptyList(),
    /** The phone can't read its own list right now, so nobody knows whether something was lost. */
    val isUnreadable: Boolean = false,
)

interface LogKeeper {
    fun observe(): Flow<Unsaved>

    fun tryAgain(id: String)

    fun forget(id: String)
}

/** Everything about what is on its way at one moment, so that nobody hears of a write without hearing what it is. */
internal data class Unsettled(
    /** From the tap until Firestore has answered, in the order they were made. */
    val coming: List<NotedWrite> = emptyList(),
    /** From when the phone has noted them until they have been read back. */
    val noted: List<NotedWrite> = emptyList(),
    /** From the tap until they have been checked, whether that went well or not. */
    val unchecked: List<NotedWrite> = emptyList(),
    /** Something has been noted for the household and isn't confirmed, whatever it is about. */
    val isWaiting: Boolean = false,
) {
    fun about(collections: Set<String>): Unsettled {
        fun List<NotedWrite>.inThem() = filter { it.path.substringBeforeLast('/') in collections }
        return copy(coming = coming.inThem(), noted = noted.inThem(), unchecked = unchecked.inThem())
    }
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

    private val underway = MutableStateFlow(Underway())

    /** What may still not be stored. */
    internal fun unsettled(session: Session): Flow<Unsettled> =
        combine(underway, saved.observe()) { underway, logs ->
            Unsettled(
                coming = underway.unanswered.flatMap { it.writes },
                noted =
                    logs
                        ?.logs
                        .orEmpty()
                        .filter { it.isWaiting }
                        .flatMap { it.writes },
                unchecked = underway.unchecked.flatMap { it.writes },
                isWaiting = logs?.isWaitingFor(session.uid, session.householdId) != false,
            )
        }.distinctUntilChanged()

    /** Counted from the tap, because it takes a moment before a log is noted. In the order they were made. */
    private data class Underway(
        val unanswered: List<Batch> = emptyList(),
        val unchecked: List<Batch> = emptyList(),
    ) {
        operator fun plus(batch: Batch) = Underway(unanswered + batch, unchecked + batch)

        operator fun minus(batch: Batch) = Underway(unanswered - batch, unchecked - batch)

        fun answered(batch: Batch) = copy(unanswered = unanswered - batch)
    }

    private class Batch(
        val writes: List<NotedWrite>,
        /** Not noted yet when this was made, and shown as if they were. */
        val builtOn: List<Batch>,
    ) {
        @Volatile
        var isNoted: Boolean? = null
    }

    /**
     * Returns once the server has answered. Goes on if the caller stops waiting. What was worked out from a write that
     * couldn't be noted isn't stored either. Starts at once, so that writes are noted in the order they were made.
     */
    suspend fun write(
        session: Session,
        fill: Writes.() -> Unit,
    ) {
        val writes = Writes().apply(fill).all.toList()
        val before = underway.value.unanswered
        val batch = Batch(writes, before.filter { it.isNoted != true && writes.mayBuildOn(it.writes) })
        underway.update { it + batch }
        scope
            .async(start = CoroutineStart.UNDISPATCHED) {
                try {
                    noteAndSend(session, batch)
                } finally {
                    underway.update { it - batch }
                }
            }.await()
    }

    private suspend fun noteAndSend(
        session: Session,
        batch: Batch,
    ) {
        val (log, sent) =
            writing.withLock {
                batch.isNoted = false
                if (batch.builtOn.any { it.isNoted == false }) throw NotNotedException()
                val log = noteFor(session, batch.writes)
                try {
                    saved.change { it.noted(log) }
                } catch (e: IOException) {
                    if (log.standsAlone) saved.keepUnwritten(log)
                    throw NotNotedException(e)
                }
                batch.isNoted = true
                confirmLater()
                log to send(log).addOnCompleteListener(Runnable::run) { underway.update { it.answered(batch) } }
            }
        try {
            sent.await()
        } catch (e: FirebaseException) {
            update { it.answered(log, UnsavedLog.State.LOST) }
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
                if (seen.isJudged) seen.copy(beside = seen.judgedWith(Source.CACHE, writes).known()) else seen
            }
        return UnsavedLog(
            id = UUID.randomUUID().toString(),
            uid = session.uid,
            householdId = session.householdId,
            at = clock.instant(),
            householdZone = session.timeZone,
            writes = noted,
            dogName = dogName(noted),
            foodNames = foodNames(noted),
        )
    }

    private suspend fun foodNames(writes: List<NotedWrite>): Map<String, String> {
        val names = mutableMapOf<String, String>()
        for (write in writes.filter { it.settingKind == "foodMix" }) {
            val foods = checkNotNull(firestore.document(write.path).parent.parent).collection("foods")
            val setting = settingFrom(write.path.substringAfterLast("/"), write.after.documentForFirestore())
            val parts = (setting?.value as? FoodMix)?.parts.orEmpty()
            for (id in parts.flatMap { listOfNotNull(it.foodId, it.change?.toFoodId) }.distinct()) {
                val food = foods.document(id)
                val stored = writes.find { it.path == food.path }?.after ?: food.known()
                (stored?.get("name") as? String)?.let { names[id] = it }
            }
        }
        return names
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
    private suspend fun NotedWrite.judgedWith(
        source: Source,
        together: List<NotedWrite>,
    ): List<DocumentSnapshot> {
        val dog = checkNotNull(firestore.document(path).parent.parent)

        suspend fun all(collection: String) =
            dog
                .collection(collection)
                .get(source)
                .await()
                .documents
        val weights = if (isJudgedWithWeights) all("weights") else emptyList()
        val settings = settingKind?.let { kind -> all("settings").filter { it.get("kind") == kind } }.orEmpty()
        val paths = together.map { it.path }
        return (weights + settings).filterNot { it.reference.path in paths }
    }

    private fun List<DocumentSnapshot>.known() = associate { it.reference.path to it.plain().orEmpty() }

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
            if (logs == null) Unsaved(isUnreadable = true) else Unsaved(logs.told(uid), logs.unknown)
        }

    private fun signedIn(): Flow<String?> =
        callbackFlow {
            val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser?.uid) }
            auth.addAuthStateListener(listener)
            awaitClose { auth.removeAuthStateListener(listener) }
        }.distinctUntilChanged()

    override fun tryAgain(id: String) {
        scope.launch {
            update { it.again(id) }
            confirmLater()
            confirm()
        }
    }

    override fun forget(id: String) {
        scope.launch { saved.forget(id) }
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
        if (isSettled(uid) && saved.now()?.unknown.isNullOrEmpty()) return true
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
                    if (log.isIn(stored)) SAVED else Answer(UnsavedLog.State.LOST)
                }
            }
        }

    private suspend fun sendAgain() =
        checking.withLock {
            for (id in waiting(UnsavedLog.State.AGAIN).map { it.id }) {
                // One that was sent just before may have moved what this is built on.
                val logs = saved.now() ?: return@withLock
                val log = logs.askedFor(id) ?: continue
                settle(log) {
                    val stored = log.onServer() ?: return@settle null
                    when (logs.next(log, stored)) {
                        UnsavedLogs.Next.FOUND -> SAVED
                        UnsavedLogs.Next.OVERTAKEN -> OVERTAKEN
                        UnsavedLogs.Next.SEND ->
                            when (log.isBesideTheSame()) {
                                true -> writeUnlessOvertaken(log)
                                false -> OVERTAKEN
                                null -> null
                            }
                    }
                }
            }
        }

    /** The one that somebody has asked for once more, unless it has been removed or settled since. */
    private fun UnsavedLogs.askedFor(id: String) = logs.find { it.id == id && it.state == UnsavedLog.State.AGAIN }

    private class Answer(
        /** Null when it is stored. */
        val state: UnsavedLog.State?,
    )

    private companion object {
        val SAVED = Answer(null)
        val OVERTAKEN = Answer(UnsavedLog.State.OVERTAKEN)
    }

    /** Leaves the log as it is when the server can't be reached, or says no without this phone having been removed. */
    private suspend fun settle(
        log: UnsavedLog,
        ask: suspend () -> Answer?,
    ) {
        val answer =
            try {
                ask()
            } catch (e: FirebaseException) {
                if (e.code == PERMISSION_DENIED) isRemoved(log.uid, log.householdId)
                null
            } ?: return
        update { it.answered(log, answer.state) }
    }

    /** Null while Firestore still has something to send to one of the documents. */
    private suspend fun UnsavedLog.onServer(): Map<String, Map<String, Any?>?>? {
        val documents = writes.map { firestore.document(it.path).get(Source.SERVER).await() }
        if (documents.any { it.isUnsettled }) return null
        return documents.associate { it.reference.path to it.plain() }
    }

    /** Not what the server has, because this phone's own unsent changes lie on top. */
    private val DocumentSnapshot.isUnsettled get() = metadata.hasPendingWrites() || metadata.isFromCache

    /** Null while Firestore still has something to send to one of them. */
    private suspend fun UnsavedLog.isBesideTheSame(): Boolean? {
        for (write in writes.filter { it.isJudged }) {
            val stored = write.judgedWith(Source.SERVER, writes)
            if (stored.any { it.isUnsettled }) return null
            if (!write.isBeside(stored.known())) return false
        }
        return true
    }

    /** Sent only once its new time is noted, or it wouldn't be known again if the answer is lost. */
    private suspend fun writeUnlessOvertaken(old: UnsavedLog): Answer? {
        try {
            saved.change { it.stampedAnew(old.id, clock.instant()) }
        } catch (_: IOException) {
            return null
        }
        val logs = saved.now() ?: return null
        val log = logs.askedFor(old.id) ?: return null
        return try {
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
                    val next = listOf(old, log).map { logs.next(it, stored) }
                    when {
                        UnsavedLogs.Next.FOUND in next -> SAVED
                        next.last() == UnsavedLogs.Next.OVERTAKEN -> OVERTAKEN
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
                            SAVED
                        }
                    }
                }.await()
        } catch (e: FirebaseFirestoreException) {
            if (e.code in PASSING || isRemoved(log.uid, log.householdId)) null else Answer(UnsavedLog.State.LOST)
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
                if (from !in known.removedFrom && !localCopy.clearOnNextStart()) return false
                val refused = known.logs.filter { it.uid == uid && it.householdId == householdId }
                update { it.removed(from, refused.map { log -> log.id }.toSet()) }
            }
            "active" -> {
                val others = saved.now()?.removedFrom.orEmpty() - from
                if (isKnownRemoved(from)) {
                    if (others.isEmpty()) localCopy.keep()
                    update { it.copy(removedFrom = it.removedFrom - from) }
                }
            }
        }
        return isKnownRemoved(from)
    }

    private suspend fun isKnownRemoved(from: RemovedFrom) = from in saved.now()?.removedFrom.orEmpty()

    private suspend fun statusOnServer(from: RemovedFrom): String? =
        try {
            val member =
                firestore.document("households/${from.householdId}/members/${from.uid}").get(Source.SERVER).await()
            member.getString("status").takeUnless { member.metadata.isFromCache || member.metadata.hasPendingWrites() }
        } catch (_: FirebaseException) {
            null
        }

    /**
     * What is read from [collections], and [Observed.sent] once every log has been confirmed. A write that this reader
     * [knows] about isn't sent from the tap on. Of any other it only tells once the phone has noted it, because a page
     * has several readers, and must not hear that something is on its way before the one that knows says what.
     */
    internal fun <T> Flow<Reading<T>>.untilConfirmed(
        session: Session,
        collections: Set<String>,
        knows: (NotedWrite) -> Boolean = { true },
    ): Flow<Observed<T>> =
        combine(this, unsettled(session).map { it.about(collections) }.distinctUntilChanged()) { read, unsettled ->
            val observed = read(unsettled)
            val isOnItsWay = unsettled.isWaiting || unsettled.unchecked.any(knows)
            if (isOnItsWay) observed.copy(sent = false) else observed
        }.catch {
            if (it is AccessLostException) scope.launch { isRemoved(session) }
            throw it
        }
}

private val FirebaseException.code get() = (this as? FirebaseFirestoreException)?.code

/** Worth another try without anybody asking for it. */
private val PASSING =
    setOf(ABORTED, CANCELLED, DEADLINE_EXCEEDED, INTERNAL, RESOURCE_EXHAUSTED, UNAUTHENTICATED, UNAVAILABLE, UNKNOWN)

internal fun DocumentSnapshot.plain(): Map<String, Any?>? = data?.mapValues { (_, value) -> value.plain() }
