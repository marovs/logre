package logre.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LogreTheme { Logre() }
        }
    }
}

@Composable
private fun Logre() {
    var showsDogs by rememberSaveable { mutableStateOf(false) }
    if (showsDogs) DogScreen(onBack = { showsDogs = false }) else TodayScreen(onDogs = { showsDogs = true })
}
