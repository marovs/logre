package logre.app

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import logre.app.data.AppClock
import logre.app.data.Contacts
import logre.app.data.FirestoreBodyCheckRepository
import logre.app.data.FirestoreDogRepository
import logre.app.data.FirestoreEventRepository
import logre.app.data.FirestoreMealRepository
import logre.app.data.LocalCopy
import logre.app.data.NotedWrites
import logre.app.data.Observed
import logre.app.data.PhoneTime
import logre.app.data.SavedLogs
import logre.app.data.Session
import logre.app.data.StoredChanges
import logre.app.data.StoredContacts
import logre.app.data.UnsavedLogsFile
import logre.domain.dog.DogRecord
import logre.domain.household.InviteCode
import logre.domain.unsaved.UnsavedLogs
import org.junit.Assert.assertEquals
import org.junit.rules.ExternalResource
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.time.Clock
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds

/** A separate Firebase client with its own identity, cache and list of unsaved logs, like a second phone. */
class Phone(
    val auth: FirebaseAuth,
    val firestore: FirebaseFirestore,
    val saved: SavedLogs = SavedLogs(newList()),
    val contacts: StoredContacts = StoredContacts(newSettings()),
    val localCopy: LocalCopy = LocalCopy(newFile("marker"), contacts),
    private val changes: DataStore<Preferences> = newSettings(),
) {
    val uid: String get() = checkNotNull(auth.uid)

    @Volatile
    var timesAskedToConfirm = 0
        private set
    val writes = NotedWrites(auth, firestore, saved, localCopy, AppClock()) { timesAskedToConfirm++ }

    private val savedChanges = StoredChanges(changes)

    fun dogs(clock: Clock = AppClock()) = FirestoreDogRepository(firestore, clock, writes, savedChanges)

    /** Like Android ending the app: only what has reached the disk is left. */
    fun restarted(firestore: FirebaseFirestore) = Phone(auth, firestore, saved, contacts, localCopy, changes)

    fun meals(clock: Clock = AppClock()) = FirestoreMealRepository(firestore, clock, writes)

    fun bodyChecks(clock: Clock = AppClock()) = FirestoreBodyCheckRepository(firestore, clock, writes)

    fun events(clock: Clock = AppClock()) = FirestoreEventRepository(firestore, clock, writes)

    fun follower(clock: Clock = AppClock()): Contacts {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return Contacts(contacts, PhoneTime(clock, context.contentResolver)::now)
    }

    suspend fun store(
        session: Session,
        record: DogRecord,
    ) = firestore.store(session, record, writes)

    /** For reading after a tap, which returns before the write has been noted and sent. */
    fun <T> stored(
        session: Session,
        read: Flow<Observed<T>>,
    ): T {
        writes.waitUntilConfirmed(session)
        return waitingFor("an answer from the server") { read.first { it.current && it.sent }.value }
    }
}

fun <T> waitingFor(
    what: String,
    block: suspend () -> T,
): T =
    try {
        runBlocking { withTimeout(LIMIT) { block() } }
    } catch (e: TimeoutCancellationException) {
        throw AssertionError("Waited $LIMIT for $what", e)
    }

fun NotedWrites.waitUntilConfirmed(session: Session) {
    waitingFor("every write to be confirmed") {
        unsettled(session).first { !it.isWaiting && it.unchecked.isEmpty() }
    }
}

private val LIMIT = 30.seconds

/** The auth emulator closes a connection that has been idle for 6 s, also when the next request is on its way. */
private suspend fun FirebaseAuth.signInForTest() {
    repeat(2) {
        try {
            signInAnonymously().await()
            return
        } catch (e: FirebaseException) {
            if ("unexpected end of stream" !in e.message.orEmpty()) throw e
            Log.w("TestBackend", "Signs in again, because the auth emulator dropped the connection", e)
        }
    }
    signInAnonymously().await()
}

/** Shuts the phones down after each test. Android allows an app 100 network callbacks, and every phone holds some. */
class Phones : ExternalResource() {
    private val open = mutableListOf<Phone>()
    private val viewModels = ViewModelStore()

    fun create(
        firestorePort: Int = Backend.FIRESTORE_PORT,
        disk: DataStore<UnsavedLogs> = newList(),
    ): Phone {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = Backend.connect(context, name = UUID.randomUUID().toString(), firestorePort)
        val phone = Phone(FirebaseAuth.getInstance(app), FirebaseFirestore.getInstance(app), SavedLogs(disk))
        open += phone
        return phone
    }

    suspend fun start(
        disk: DataStore<UnsavedLogs> = newList(),
        firestorePort: Int = Backend.FIRESTORE_PORT,
    ): Phone = create(firestorePort, disk).also { it.auth.signInForTest() }

    /** Like Android ending the app: what was waiting for an answer never gets one. */
    suspend fun restart(phone: Phone): Phone {
        phone.firestore.terminate().await()
        val firestore = FirebaseFirestore.getInstance(phone.firestore.app)
        firestore.useEmulator(Backend.HOST, Backend.FIRESTORE_PORT)
        open -= phone
        return phone.restarted(firestore).also { open += it }
    }

    /** One that is left open reads on for a while, and crashes the app if it reads anew after its phone is shut down. */
    fun <T : ViewModel> closeAfterTest(viewModel: T): T =
        viewModel.also { viewModels.put(UUID.randomUUID().toString(), it) }

    fun closeViewModels() = runBlocking(Dispatchers.Main) { viewModels.clear() }

    override fun after() {
        closeViewModels()
        runBlocking { for (phone in open) phone.firestore.terminate().await() }
    }
}

fun newFile(type: String): File =
    InstrumentationRegistry
        .getInstrumentation()
        .targetContext.cacheDir
        .resolve("${UUID.randomUUID()}.$type")

fun newSettings(): DataStore<Preferences> = PreferenceDataStoreFactory.create { newFile("preferences_pb") }

fun newList(): DataStore<UnsavedLogs> = DataStoreFactory.create(UnsavedLogsFile) { newFile("unsaved") }

/** A phone that is full. What it has can still be read. */
class FullDisk(
    private val settings: DataStore<Preferences>,
) : DataStore<Preferences> by settings {
    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
        throw IOException("No space left")
}

/** Held, it takes nothing in yet, like a phone that is busy. */
class SlowDisk(
    private val list: DataStore<UnsavedLogs> = newList(),
) : DataStore<UnsavedLogs> by list {
    private val isHeld = MutableStateFlow(false)
    private val failsNext = AtomicBoolean()

    fun hold() {
        isHeld.value = true
    }

    fun release() {
        isHeld.value = false
    }

    /** Lets go, but what was held first is lost, as if the phone was full for a moment. */
    fun fail() {
        failsNext.set(true)
        release()
    }

    override suspend fun updateData(transform: suspend (UnsavedLogs) -> UnsavedLogs): UnsavedLogs {
        isHeld.first { !it }
        if (failsNext.getAndSet(false)) throw IOException("No space left")
        return list.updateData(transform)
    }
}

fun deadPort(): Int = ServerSocket(0).use { it.localPort }

/**
 * Makes a port that was dead come alive, like a phone that gets its connection back. Held, it lets nothing through yet.
 * [beforeFounding] runs when a household has been asked for, but before the server hears of it. If it fails, [close]
 * tells, because an error on the relay's own thread would stop the whole test run. With [losesAnswerToJoin], the server
 * hears of the first person who joins, but the connection breaks before the answer.
 */
class Relay(
    port: Int,
    private val target: Int,
    held: Boolean = false,
    losesAnswerToJoin: Boolean = false,
    private val beforeFounding: () -> Unit = {},
) : Closeable {
    private val server = ServerSocket(port)
    private val gate = CountDownLatch(if (held) 1 else 0)
    val reached = CountDownLatch(1)
    private val failure = AtomicReference<Throwable>()
    private val hasAnswerToLose = AtomicBoolean(losesAnswerToJoin)
    val answersLost = AtomicInteger()

    init {
        thread(isDaemon = true) {
            ignoringIoErrors {
                while (true) {
                    val client = server.accept()
                    reached.countDown()
                    gate.await()
                    val upstream = Socket(Backend.HOST, target)
                    val isBroken = AtomicBoolean()
                    copy(client, upstream) { sent ->
                        if ("minAppVersion" in sent) runCatching(beforeFounding).onFailure(failure::set)
                        if ("usedAt" in sent && hasAnswerToLose.getAndSet(false)) isBroken.set(true)
                        true
                    }
                    copy(upstream, client) {
                        if (isBroken.get()) answersLost.incrementAndGet()
                        !isBroken.get()
                    }
                }
            }
        }
    }

    private fun copy(
        from: Socket,
        to: Socket,
        passes: (String) -> Boolean,
    ) = thread(isDaemon = true) {
        ignoringIoErrors {
            val bytes = ByteArray(64 * 1024)
            while (true) {
                val count = from.getInputStream().read(bytes)
                if (count < 0) break
                if (!passes(String(bytes, 0, count, Charsets.ISO_8859_1))) break
                to.getOutputStream().write(bytes, 0, count)
            }
        }
        ignoringIoErrors { from.close() }
        ignoringIoErrors { to.close() }
    }

    private fun ignoringIoErrors(block: () -> Unit) {
        try {
            block()
        } catch (_: IOException) {
        }
    }

    fun release() = gate.countDown()

    override fun close() {
        release()
        server.close()
        failure.get()?.let { throw it }
    }
}

/** Writes past the security rules, for states the app can't reach yet, such as a second member. */
object Admin {
    fun setHousehold(
        householdId: String,
        founder: String,
    ) = send("PATCH", "/households/$householdId", """{"fields":{"createdBy":{"stringValue":"$founder"}}}""")

    fun setMinAppVersion(
        householdId: String,
        version: Long,
    ) {
        val fields = """{"fields":{"minAppVersion":{"integerValue":"$version"}}}"""
        send("PATCH", "/households/$householdId?updateMask.fieldPaths=minAppVersion", fields)
    }

    fun setMember(
        householdId: String,
        uid: String,
        status: String,
    ) {
        val fields =
            """{"fields":{"name":{"stringValue":"Test"},"status":{"stringValue":"$status"},""" +
                """"joinedAt":{"timestampValue":"2026-12-28T12:00:00Z"}}}"""
        send("PATCH", "/households/$householdId/members/$uid", fields)
    }

    /** As a newer app could have stored it. */
    fun setEvent(
        householdId: String,
        dogId: String,
        type: String,
        startedAt: Instant,
    ) {
        val fields =
            """{"fields":{"type":{"stringValue":"$type"},"startedAt":{"timestampValue":"$startedAt"},""" +
                """"details":{"mapValue":{}}}}"""
        send("PATCH", "/households/$householdId/dogs/$dogId/events/$type", fields)
    }

    fun setInvite(
        code: InviteCode,
        householdId: String,
        createdBy: String,
        expiresAt: Instant,
    ) {
        val fields =
            """{"fields":{"householdId":{"stringValue":"$householdId"},"householdName":{"stringValue":"Test"},""" +
                """"createdBy":{"stringValue":"$createdBy"},"expiresAt":{"timestampValue":"$expiresAt"}}}"""
        send("PATCH", "/invites/${code.secret}", fields)
    }

    fun countHouseholdsFoundedBy(uid: String): Int {
        val query =
            """{"structuredQuery":{"from":[{"collectionId":"households"}],"where":{"fieldFilter":""" +
                """{"field":{"fieldPath":"createdBy"},"op":"EQUAL","value":{"stringValue":"$uid"}}}}}"""
        return Regex("\"document\":").findAll(send("POST", ":runQuery", query)).count()
    }

    private fun send(
        method: String,
        path: String,
        body: String,
    ): String {
        val documents = "projects/${Backend.PROJECT_ID}/databases/(default)/documents"
        val url = URL("http://${Backend.HOST}:${Backend.FIRESTORE_PORT}/v1/$documents$path")
        val connection = url.openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.setRequestProperty("Authorization", "Bearer owner")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.doOutput = true
        connection.outputStream.use { it.write(body.toByteArray()) }
        assertEquals(200, connection.responseCode)
        return connection.inputStream.use { it.reader().readText() }
    }
}
