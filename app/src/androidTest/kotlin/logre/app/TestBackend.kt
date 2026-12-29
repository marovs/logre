package logre.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import logre.domain.DogRecord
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
import java.util.UUID
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/** A separate Firebase client with its own identity, cache and list of unsaved logs, like a second phone. */
class Phone(
    val auth: FirebaseAuth,
    val firestore: FirebaseFirestore,
    val saved: SavedLogs = SavedLogs(newSettings()),
    val localCopy: LocalCopy = LocalCopy(newFile("marker")),
) {
    val uid: String get() = checkNotNull(auth.uid)
    var timesAskedToConfirm = 0
        private set
    val writes = NotedWrites(auth, firestore, saved, localCopy, Clock.systemUTC()) { timesAskedToConfirm++ }

    fun dogs(clock: Clock = Clock.systemUTC()) = FirestoreDogRepository(firestore, clock, writes)

    fun meals(clock: Clock = Clock.systemUTC()) = FirestoreMealRepository(firestore, clock, writes)

    suspend fun store(
        session: Session,
        record: DogRecord,
    ) = firestore.store(session, record, writes)
}

/** Shuts the phones down after each test. Android allows an app 100 network callbacks, and every phone holds some. */
class Phones : ExternalResource() {
    private val open = mutableListOf<Phone>()

    fun create(firestorePort: Int = Backend.FIRESTORE_PORT): Phone {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = Backend.connect(context, name = UUID.randomUUID().toString(), firestorePort)
        return Phone(FirebaseAuth.getInstance(app), FirebaseFirestore.getInstance(app)).also { open += it }
    }

    suspend fun start(): Phone = create().also { it.auth.signInAnonymously().await() }

    /** Like Android ending the app: what was waiting for an answer never gets one. */
    suspend fun restart(phone: Phone): Phone {
        phone.firestore.terminate().await()
        val firestore = FirebaseFirestore.getInstance(phone.firestore.app)
        firestore.useEmulator(Backend.HOST, Backend.FIRESTORE_PORT)
        open -= phone
        return Phone(phone.auth, firestore, phone.saved, phone.localCopy).also { open += it }
    }

    override fun after() = runBlocking { for (phone in open) phone.firestore.terminate().await() }
}

fun newFile(type: String): File =
    InstrumentationRegistry
        .getInstrumentation()
        .targetContext.cacheDir
        .resolve("${UUID.randomUUID()}.$type")

fun newSettings(): DataStore<Preferences> = PreferenceDataStoreFactory.create { newFile("preferences_pb") }

/**
 * Makes a port that was dead come alive, like a phone that gets its connection back. Held, it lets nothing through yet.
 * [beforeFounding] runs when a household has been asked for, but before the server hears of it.
 */
class Relay(
    port: Int,
    private val target: Int,
    held: Boolean = false,
    private val beforeFounding: () -> Unit = {},
) : Closeable {
    private val server = ServerSocket(port)
    private val gate = CountDownLatch(if (held) 1 else 0)
    val reached = CountDownLatch(1)

    init {
        thread(isDaemon = true) {
            ignoringIoErrors {
                while (true) {
                    val client = server.accept()
                    reached.countDown()
                    gate.await()
                    val upstream = Socket(Backend.HOST, target)
                    copy(client, upstream) { if ("minAppVersion" in it) beforeFounding() }
                    copy(upstream, client) {}
                }
            }
        }
    }

    private fun copy(
        from: Socket,
        to: Socket,
        before: (String) -> Unit,
    ) = thread(isDaemon = true) {
        ignoringIoErrors {
            val bytes = ByteArray(64 * 1024)
            while (true) {
                val count = from.getInputStream().read(bytes)
                if (count < 0) break
                before(String(bytes, 0, count, Charsets.ISO_8859_1))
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
    }
}

/** Writes past the security rules, for states the app can't reach yet, such as a second member. */
object Admin {
    fun setHousehold(
        householdId: String,
        founder: String,
    ) = send("PATCH", "/households/$householdId", """{"fields":{"createdBy":{"stringValue":"$founder"}}}""")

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
