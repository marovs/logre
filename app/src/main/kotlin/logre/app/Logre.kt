package logre.app

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import logre.app.data.LogKeeper
import logre.app.data.SavedHousehold
import logre.app.dog.BodyScreen
import logre.app.dog.BodyState
import logre.app.dog.BodyViewModel
import logre.app.dog.DogPage
import logre.app.dog.DogScreen
import logre.app.dog.DogState
import logre.app.dog.DogViewModel
import logre.app.dog.WeightScreen
import logre.app.food.FoodScreen
import logre.app.food.FoodState
import logre.app.food.FoodViewModel
import logre.app.household.HouseholdScreen
import logre.app.household.HouseholdState
import logre.app.household.HouseholdViewModel
import logre.app.today.TodayPage
import logre.app.today.TodayScreen
import logre.app.today.TodayState
import logre.app.today.TodayViewModel
import logre.app.ui.rememberSaved
import kotlin.time.Duration.Companion.seconds

/**
 * The app once the phone has a household. The dog that is shown follows along from part to part. Joining gives new view
 * models, so that nothing from another household is left in them.
 */
@Composable
internal fun Logre(
    present: SavedHousehold.Present,
    logs: LogKeeper,
    onJoin: () -> Unit,
    id: String = "${present.session.householdId} ${present.joinedAt}",
    today: TodayViewModel = viewModel(key = "today $id", factory = ViewModels.today),
    dogs: DogViewModel = viewModel(key = "dogs $id", factory = ViewModels.dogs),
    food: FoodViewModel = viewModel(key = "food $id", factory = ViewModels.food),
    body: BodyViewModel = viewModel(key = "body $id", factory = ViewModels.body),
    household: HouseholdViewModel = viewModel(key = "household $id", factory = ViewModels.household),
) {
    var place by rememberSaved { Place() }
    val pages = rememberSaveableStateHolder()

    fun go(to: Place) {
        if (place.part == Part.DOG) dogs.selectedId?.let(today::select)
        val onToday =
            (today.state.value as? TodayPage)
                ?.shown
                ?.record
                ?.dog
                ?.id
        val isAnother = place.part == Part.TODAY && onToday != null && onToday != dogs.selectedId
        if (isAnother) dogs.select(onToday)
        place = if (isAnother) to.closeInDog() else to
    }

    fun openWeight() {
        pages.removeState(Page.WEIGHT.name)
        place = place.openWeight()
    }

    fun openFood(dogId: String) {
        dogs.select(dogId)
        food.select(dogId)
        pages.removeState(Page.FOOD.name)
        place = place.openFood()
    }

    fun openBody(dogId: String) {
        body.select(dogId)
        pages.removeState(Page.BODY.name)
        place = place.openBody()
    }

    BackHandler(enabled = place.part != Part.TODAY) { go(place.back()) }
    val dogName = dogName(place.page, today, dogs)
    val bar = @Composable { PartBar(place.part, dogName) { go(place.choose(it)) } }
    val isTime = isTimeForTheBar(place.page, today)
    Frame(logs, bar.takeIf { isTime && hasBar(place.page, today, dogs, food, body, household) }) {
        pages.SaveableStateProvider(place.page.name) {
            when (place.page) {
                Page.TODAY ->
                    TodayScreen(
                        onDogs = { go(place.closeInDog().choose(Part.DOG)) },
                        onFood = ::openFood,
                        onJoin = onJoin,
                        viewModel = today,
                    )
                Page.DOG -> DogScreen(::openWeight, ::openFood, ::openBody, onJoin, dogs)
                Page.WEIGHT -> WeightScreen(onBack = { go(place.back()) }, onJoin, dogs)
                Page.BODY -> BodyScreen(onBack = { go(place.back()) }, onJoin, body)
                Page.FOOD -> FoodScreen(onBack = { go(place.back()) }, onJoin, food)
                Page.HOUSEHOLD -> HouseholdScreen(onJoin, household)
            }
        }
    }
}

/** The only dog, as a page has last read it. To read it just for the bar would make the app start slower. */
@Composable
private fun dogName(
    page: Page,
    today: TodayViewModel,
    dogs: DogViewModel,
): String? {
    var last by rememberSaveable { mutableStateOf<String?>(null) }
    val read =
        when (page) {
            Page.TODAY -> (today.state.collectAsStateWithLifecycle().value as? TodayPage)?.dogs
            Page.DOG, Page.WEIGHT -> (dogs.state.collectAsStateWithLifecycle().value as? DogPage)?.dogs
            Page.BODY, Page.FOOD, Page.HOUSEHOLD -> null
        }
    val name = if (read == null) last else read.singleOrNull()?.name
    SideEffect { last = name }
    return name
}

/** When the app starts, the meals are drawn first. To draw the bar takes time, and it moves nothing when it comes. */
@Composable
private fun isTimeForTheBar(
    page: Page,
    today: TodayViewModel,
): Boolean {
    var isTime by remember { mutableStateOf(page != Page.TODAY) }
    LaunchedEffect(Unit) {
        if (isTime) return@LaunchedEffect
        withTimeoutOrNull(1.seconds) {
            today.state.first {
                if (it is TodayPage) it.shown != null || it.dogs.isEmpty() else it != TodayState.Loading
            }
        }
        repeat(2) { withFrameNanos {} }
        isTime = true
    }
    return isTime
}

/** Not while something is filled in, nor when the phone has lost access, because every part would say the same. */
@Composable
private fun hasBar(
    page: Page,
    today: TodayViewModel,
    dogs: DogViewModel,
    food: FoodViewModel,
    body: BodyViewModel,
    household: HouseholdViewModel,
): Boolean =
    when (page) {
        Page.TODAY -> {
            val state by today.state.collectAsStateWithLifecycle()
            val meal by today.mealForm.collectAsStateWithLifecycle()
            val adult by today.adultForm.collectAsStateWithLifecycle()
            val trip by today.trips.form.collectAsStateWithLifecycle()
            val treat by today.treats.form.collectAsStateWithLifecycle()
            val isOnPage = trip?.isPage == true || treat?.isPage == true
            state != TodayState.AccessLost && meal == null && adult == null && !isOnPage
        }
        Page.DOG, Page.WEIGHT -> {
            val state by dogs.state.collectAsStateWithLifecycle()
            val form by dogs.form.collectAsStateWithLifecycle()
            state != DogState.AccessLost && form == null
        }
        Page.BODY -> {
            val state by body.state.collectAsStateWithLifecycle()
            val form by body.form.collectAsStateWithLifecycle()
            state != BodyState.AccessLost && form == null
        }
        Page.FOOD -> {
            val state by food.state.collectAsStateWithLifecycle()
            val form by food.form.collectAsStateWithLifecycle()
            state != FoodState.AccessLost && form == null
        }
        Page.HOUSEHOLD -> household.state.collectAsStateWithLifecycle().value != HouseholdState.AccessLost
    }
