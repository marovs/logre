package logre.app

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.initialize

/** Release builds talk to the real project. The names come from google-services.json when the app is built. */
object Backend {
    fun connect(context: Context): FirebaseApp {
        val options =
            FirebaseOptions
                .Builder()
                .setProjectId(context.getString(R.string.firebase_project))
                .setApplicationId(context.getString(R.string.firebase_app))
                .setApiKey(context.getString(R.string.firebase_key))
                .build()
        return Firebase.initialize(context, options)
    }
}
