package logre.app

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.initialize

/** Debug builds talk to the Firebase emulators, reached through `adb reverse`. */
object Backend {
    const val PROJECT_ID = "demo-logre"
    const val HOST = "127.0.0.1"
    const val FIRESTORE_PORT = 8787
    const val AUTH_PORT = 9787

    fun connect(
        context: Context,
        name: String = FirebaseApp.DEFAULT_APP_NAME,
        firestorePort: Int = FIRESTORE_PORT,
    ): FirebaseApp {
        val options =
            FirebaseOptions
                .Builder()
                .setProjectId(PROJECT_ID)
                .setApplicationId("1:1:android:1")
                .setApiKey("demo")
                .build()
        return Firebase.initialize(context, options, name).also {
            FirebaseAuth.getInstance(it).useEmulator(HOST, AUTH_PORT)
            FirebaseFirestore.getInstance(it).useEmulator(HOST, firestorePort)
        }
    }
}
