package logre.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LogreTheme {
                val start: StartViewModel = viewModel(factory = StartViewModel.Factory)
                StartScreen(start) { household -> Logre(household, onJoin = { start.open(StartStep.JOIN) }) }
            }
        }
    }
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
