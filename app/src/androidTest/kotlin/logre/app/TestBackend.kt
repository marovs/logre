package logre.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await
import org.junit.Assert.assertEquals
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** A separate Firebase client with its own identity and cache, like a second phone. */
class Phone private constructor(
    val auth: FirebaseAuth,
    val firestore: FirebaseFirestore,
) {
    val uid: String get() = checkNotNull(auth.uid)

    companion object {
        fun create(firestorePort: Int = Backend.FIRESTORE_PORT): Phone {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val app = Backend.connect(context, name = UUID.randomUUID().toString(), firestorePort)
            return Phone(FirebaseAuth.getInstance(app), FirebaseFirestore.getInstance(app))
        }

        suspend fun start(): Phone = create().also { it.auth.signInAnonymously().await() }
    }
}

fun newSettings(): DataStore<Preferences> {
    val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
    return PreferenceDataStoreFactory.create { folder.resolve("${UUID.randomUUID()}.preferences_pb") }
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
