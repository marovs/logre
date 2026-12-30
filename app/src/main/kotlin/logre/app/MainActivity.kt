package logre.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import logre.app.start.StartScreen
import logre.app.start.StartStep
import logre.app.start.StartViewModel
import logre.app.ui.LogreTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val writes = (application as LogreApplication).writes
        setContent {
            LogreTheme {
                val start: StartViewModel = viewModel(factory = ViewModels.start)
                StartScreen(start, around = { page -> Frame(writes, screen = page) }) { household ->
                    val session = household.session
                    val version: VersionViewModel =
                        viewModel(key = "version ${session.householdId}", factory = ViewModels.version(session))
                    val isTooOld by version.isTooOld.collectAsStateWithLifecycle()
                    NewEnough(isTooOld, writes) {
                        Logre(household, writes, onJoin = { start.open(StartStep.JOIN) })
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as LogreApplication).writes.resume()
    }
}
