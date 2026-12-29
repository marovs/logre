package logre.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import logre.domain.UnsavedLogs

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LogreTheme { WithUnsaved((application as LogreApplication).writes) { Logre() } }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as LogreApplication).writes.resume()
    }
}

/** Around every screen, so that nobody misses that a log was lost. */
@Composable
private fun WithUnsaved(
    logs: LogKeeper,
    screen: @Composable () -> Unit,
) = Column {
    val unsaved by remember(logs) { logs.observe() }.collectAsStateWithLifecycle(UnsavedLogs())
    val taken = if (unsaved.told.isEmpty()) WindowInsets() else WindowInsets.navigationBars
    Box(Modifier.weight(1f).consumeWindowInsets(taken)) { screen() }
    UnsavedBar(unsaved, logs::tryAgain, logs::forget)
}

private enum class Screen { TODAY, DOGS, FOOD_FROM_TODAY, FOOD_FROM_DOGS }

/** The dog that is shown follows along from screen to screen. */
@Composable
private fun Logre(
    today: TodayViewModel = viewModel(factory = TodayViewModel.Factory),
    dogs: DogViewModel = viewModel(factory = DogViewModel.Factory),
    food: FoodViewModel = viewModel(factory = FoodViewModel.Factory),
) {
    var screen by rememberSaved { Screen.TODAY }
    when (screen) {
        Screen.TODAY ->
            TodayScreen(
                onDogs = { dogId ->
                    if (dogId != null) dogs.select(dogId)
                    screen = Screen.DOGS
                },
                onFood = { dogId ->
                    food.select(dogId)
                    screen = Screen.FOOD_FROM_TODAY
                },
                viewModel = today,
            )
        Screen.DOGS ->
            DogScreen(
                onBack = {
                    dogs.selectedId?.let(today::select)
                    screen = Screen.TODAY
                },
                onFood = { dogId ->
                    food.select(dogId)
                    screen = Screen.FOOD_FROM_DOGS
                },
                viewModel = dogs,
            )
        Screen.FOOD_FROM_TODAY -> FoodScreen(onBack = { screen = Screen.TODAY }, viewModel = food)
        Screen.FOOD_FROM_DOGS -> FoodScreen(onBack = { screen = Screen.DOGS }, viewModel = food)
    }
}
