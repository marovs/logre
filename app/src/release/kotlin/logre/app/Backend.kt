package logre.app

import android.content.Context
import com.google.firebase.FirebaseApp

object Backend {
    fun connect(context: Context): FirebaseApp =
        checkNotNull(FirebaseApp.initializeApp(context)) { "google-services.json is missing" }
}
