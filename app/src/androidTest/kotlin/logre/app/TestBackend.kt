package logre.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.Assert.assertEquals
import org.junit.rules.ExternalResource
import java.io.Closeable
import java.io.IOException
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.UUID
import kotlin.concurrent.thread

/** A separate Firebase client with its own identity and cache, like a second phone. */
class Phone(
    val auth: FirebaseAuth,
    val firestore: FirebaseFirestore,
) {
    val uid: String get() = checkNotNull(auth.uid)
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

    override fun after() = runBlocking { for (phone in open) phone.firestore.terminate().await() }
}

fun newSettings(): DataStore<Preferences> {
    val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
    return PreferenceDataStoreFactory.create { folder.resolve("${UUID.randomUUID()}.preferences_pb") }
}

/** Makes a port that was dead come alive, like a phone that gets its connection back. */
class Relay(
    port: Int,
    private val target: Int,
) : Closeable {
    private val server = ServerSocket(port)

    init {
        thread(isDaemon = true) {
            ignoringIoErrors {
                while (true) {
                    val client = server.accept()
                    val upstream = Socket(Backend.HOST, target)
                    copy(client, upstream)
                    copy(upstream, client)
                }
            }
        }
    }

    private fun copy(
        from: Socket,
        to: Socket,
    ) = thread(isDaemon = true) {
        ignoringIoErrors { from.getInputStream().copyTo(to.getOutputStream()) }
        ignoringIoErrors { from.close() }
        ignoringIoErrors { to.close() }
    }

    private fun ignoringIoErrors(block: () -> Unit) {
        try {
            block()
        } catch (_: IOException) {
        }
    }

    override fun close() = server.close()
}

/** Writes past the security rules, for states the app can't reach yet, such as a second member. */
object Admin {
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
