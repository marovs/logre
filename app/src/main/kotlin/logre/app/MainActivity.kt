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
import logre.app.data.LogKeeper
import logre.app.data.SavedHousehold
import logre.app.data.Unsaved
import logre.app.dog.DogScreen
import logre.app.dog.DogViewModel
import logre.app.food.FoodScreen
import logre.app.food.FoodViewModel
import logre.app.household.HouseholdScreen
import logre.app.household.HouseholdViewModel
import logre.app.start.StartScreen
import logre.app.start.StartStep
import logre.app.start.StartViewModel
import logre.app.today.TodayScreen
import logre.app.today.TodayViewModel
import logre.app.ui.LogreTheme
import logre.app.ui.rememberSaved
import logre.app.unsaved.UnsavedBar

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LogreTheme {
                WithUnsaved((application as LogreApplication).writes) {
                    val start: StartViewModel = viewModel(factory = StartViewModel.Factory)
                    StartScreen(start) { household -> Logre(household, onJoin = { start.open(StartStep.JOIN) }) }
                }
            }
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
    val unsaved by remember(logs) { logs.observe() }.collectAsStateWithLifecycle(Unsaved())
    val taken = if (unsaved == Unsaved()) WindowInsets() else WindowInsets.navigationBars
    Box(Modifier.weight(1f).consumeWindowInsets(taken)) { screen() }
    UnsavedBar(unsaved, logs::tryAgain, logs::forget)
}

private enum class Screen { TODAY, HOUSEHOLD, DOGS, FOOD_FROM_TODAY, FOOD_FROM_DOGS }

/**
 * The dog that is shown follows along from screen to screen. Joining gives new view models, so that nothing from another
 * household is left in them.
 */
@Composable
private fun Logre(
    present: SavedHousehold.Present,
    onJoin: () -> Unit,
    id: String = "${present.session.householdId} ${present.joinedAt}",
    today: TodayViewModel = viewModel(key = "today $id", factory = TodayViewModel.Factory),
    dogs: DogViewModel = viewModel(key = "dogs $id", factory = DogViewModel.Factory),
    food: FoodViewModel = viewModel(key = "food $id", factory = FoodViewModel.Factory),
    household: HouseholdViewModel = viewModel(key = "household $id", factory = HouseholdViewModel.Factory),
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
                onHousehold = { screen = Screen.HOUSEHOLD },
                onJoin = onJoin,
                viewModel = today,
            )
        Screen.HOUSEHOLD -> HouseholdScreen({ screen = Screen.TODAY }, onJoin, household)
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
                onJoin = onJoin,
                viewModel = dogs,
            )
        Screen.FOOD_FROM_TODAY -> FoodScreen(onBack = { screen = Screen.TODAY }, onJoin, food)
        Screen.FOOD_FROM_DOGS -> FoodScreen(onBack = { screen = Screen.DOGS }, onJoin, food)
    }
}
