package logre.app

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedDispatcher
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import logre.app.data.Session
import logre.app.dog.BodyScreen
import logre.app.dog.BodyViewModel
import logre.app.dog.DogScreen
import logre.app.dog.DogViewModel
import logre.app.dog.WeightScreen
import logre.app.food.FoodForm
import logre.app.food.FoodScreen
import logre.app.food.FoodViewModel
import logre.app.today.TodayScreen
import logre.app.today.TodayViewModel
import logre.app.ui.LogreTheme
import logre.domain.dog.Activity
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.LifeStage
import logre.domain.dog.MealSlots
import logre.domain.dog.Setting
import logre.domain.dog.SettingValue
import logre.domain.dog.TreatShare
import logre.domain.food.ServedFood
import logre.domain.food.savedMealSlots
import logre.domain.meal.MealEntry
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.shadows.ShadowDialog
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Nothing typed is thrown away without a question, in any form, whichever way it is left. */
@RunWith(ParameterizedRobolectricTestRunner::class)
internal class LeavingTest(
    private val place: Place,
) {
    /** Where something is typed: the field, what it holds when it is opened, and what is typed. */
    enum class Place(
        @StringRes val field: Int,
        val shown: String,
        val typed: String,
        /** What the question must say when somebody else changes the same thing. */
        @StringRes val news: Int? = R.string.changed_meanwhile,
        val of: String? = null,
    ) {
        NEW_DOG(R.string.name, "", "New", news = null),
        FIRST_WEIGHT(R.string.weight, "", "3.9", news = null),
        DOG(R.string.name, "Ada", "Ada II"),
        NEW_WEIGHT(R.string.weight, "", "3.9", news = null),
        WEIGHT(R.string.weight, "3.47", "3.9"),
        NEW_FOOD(R.string.food_name, "", "New", news = null),
        FOOD(R.string.food_name, "Dry test", "Other"),
        SHARES(R.string.share_of, "70", "60", of = "Dry test"),
        MEALS(R.string.share_of_day, "40", "30"),
        AMOUNT(R.string.percent, "10", "20"),
        TREATS(R.string.percent, "0", "5"),
        TREAT(R.string.name, "", "New", news = null),
        NAP(R.string.note, "", "New", news = null),
        ACTIVITY(R.string.note, "", "New", news = null),
        NEW_MEAL(R.string.grams_of_food, "", "21", R.string.already_logged, of = "Wet test"),
        MEAL(R.string.grams_of_food, "20", "21", of = "Dry test"),
        ADULT(R.string.target_weight, "8", "8.5"),
        BODY(R.string.note, "", "New", news = null),
        START_CHANGE(R.string.number_of_days, "", "7"),
        CHANGE_DAYS(R.string.days_left, "4", "8"),
        ;

        companion object {
            val aboutFood = setOf(NEW_FOOD, FOOD, SHARES, MEALS, AMOUNT, TREATS, START_CHANGE, CHANGE_DAYS)
        }

        val isDialog get() = this == NEW_WEIGHT || this == WEIGHT
    }

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val zone = ZoneId.of("Europe/Oslo")
    private val session = Session("ann", "home", zone)
    private val clock = TestClock(Instant.parse("2026-12-28T12:00:00Z"))
    private val today = LocalDate.of(2026, 12, 28)
    private val dogs = FakeDogs(clock)
    private val meals = FakeMeals()
    private var saved = List(4) { SavedStateHandle() }
    private lateinit var dog: DogViewModel
    private lateinit var food: FoodViewModel
    private lateinit var day: TodayViewModel
    private lateinit var body: BodyViewModel
    private val checks = FakeBodyChecks(clock)
    private val restoration by lazy { StateRestorationTester(compose) }

    private val logged =
        MealEntry(
            "ann",
            "ann",
            MealEntry.State.GIVEN,
            clock.now,
            foods = listOf(ServedFood("dry", "Dry test", 20, 3_800)),
        )

    private fun DogRecord.with(
        value: SettingValue,
        by: String,
    ) = copy(settings = settings + Setting("$value", value, clock.now, clock.now, updatedBy = by))

    private fun changing(change: FoodChange) = FoodMix(listOf(FoodPart("dry", 70, change), FoodPart("wet", 30)))

    private fun record(): DogRecord {
        val puppy = fedPuppy("Ada", today)
        return when (place) {
            Place.AMOUNT -> puppy.with(Amount.Calculated(-10), "ann")
            Place.CHANGE_DAYS -> puppy.with(changing(FoodChange.Running("wet", today, 5)), "ann")
            Place.ADULT -> puppy.copy(dog = puppy.dog.copy(birthDate = today.minusWeeks(60)))
            else -> puppy
        }
    }

    private fun start() {
        dog = DogViewModel(FakeSessions(session), dogs, FakeContacts(clock).follow(), clock, saved[0])
        food = FoodViewModel(FakeSessions(session), dogs, FakeContacts(clock).follow(), clock, saved[1])
        body = BodyViewModel(FakeSessions(session), dogs, checks, FakeContacts(clock).follow(), clock, saved[3])
        day =
            TodayViewModel(
                FakeSessions(session),
                dogs,
                meals,
                FakeEvents(clock),
                FakeMembers(),
                FakeClosedNotices(),
                FakeContacts(clock, SystemClock::uptimeMillis).follow(),
                clock,
                saved[2],
            )
    }

    @Composable
    private fun Screen() =
        when (place) {
            Place.NEW_DOG, Place.FIRST_WEIGHT, Place.DOG, Place.NEW_WEIGHT -> DogScreen({}, {}, {}, {}, dog)
            Place.WEIGHT -> WeightScreen({}, {}, dog)
            in Place.aboutFood -> FoodScreen({}, {}, food)
            Place.BODY -> BodyScreen({}, {}, body)
            else -> TodayScreen({}, {}, {}, day)
        }

    private fun shownMeal() = checkNotNull(checkNotNull(day.state.value.ready).shown).meals.first()

    @Before
    fun setUp() {
        dogs.records.value = listOf(record())
        start()
        restoration.setContent { LogreTheme { Screen() } }
        compose.waitUntil(TIMEOUT) {
            when (place) {
                Place.NEW_DOG, Place.FIRST_WEIGHT, Place.DOG, Place.NEW_WEIGHT, Place.WEIGHT ->
                    dog.state.value.ready
                        ?.shown
                in Place.aboutFood ->
                    food.state.value.ready
                        ?.record
                Place.BODY ->
                    body.state.value.ready
                        ?.checks
                else ->
                    day.state.value.ready
                        ?.shown
            } != null
        }
        if (place == Place.MEAL) {
            meals.put("Ada", shownMeal().meal.key, logged)
            compose.waitUntil(TIMEOUT) { shownMeal().meal.entries.isNotEmpty() }
        }
        open()
        assertOpen(true)
    }

    private fun open() {
        when (place) {
            Place.NEW_DOG, Place.FIRST_WEIGHT -> dog.startAdding()
            Place.DOG -> dog.startEditing("Ada", reviewsAdultWeight = false)
            Place.NEW_WEIGHT -> tap(R.string.log_weight)
            Place.WEIGHT -> {
                tap(R.string.weight_in_use)
                compose.onNodeWithText(text(R.string.change)).performClick()
            }
            Place.NEW_FOOD -> food.open("Ada", FoodForm.Kind.FOOD)
            Place.FOOD -> food.open("Ada", FoodForm.Kind.FOOD, record().foods.first())
            Place.SHARES -> food.open("Ada", FoodForm.Kind.SHARES)
            Place.MEALS -> food.open("Ada", FoodForm.Kind.MEALS)
            Place.AMOUNT -> food.open("Ada", FoodForm.Kind.AMOUNT)
            Place.TREATS -> food.open("Ada", FoodForm.Kind.TREATS)
            Place.TREAT -> day.treats.open("Ada")
            Place.NAP -> {
                day.naps.open("Ada")
                day.naps.openPage()
            }
            Place.ACTIVITY -> {
                day.exercises.open("Ada")
                day.exercises.openPage()
            }
            Place.START_CHANGE -> food.open("Ada", FoodForm.Kind.START_CHANGE)
            Place.CHANGE_DAYS -> food.open("Ada", FoodForm.Kind.CHANGE_DAYS)
            Place.NEW_MEAL -> {
                val shown = shownMeal()
                day.open("Ada", shown.copy(planned = null))
            }
            Place.MEAL -> day.open("Ada", shownMeal(), logged)
            Place.ADULT -> day.openAdultForm("Ada")
            Place.BODY -> body.open("Ada")
        }
        compose.waitForIdle()
    }

    private fun somebodyElseChangesIt() {
        val key = if (place == Place.NEW_MEAL || place == Place.MEAL) shownMeal().meal.key else null
        clock.now = clock.now.plusSeconds(60)
        val now = clock.now
        when (place) {
            Place.NEW_MEAL -> meals.put("Ada", checkNotNull(key), logged.copy(by = "bo", doneBy = "bo"))
            Place.MEAL -> meals.put("Ada", checkNotNull(key), logged.copy(at = now))
            else ->
                dogs.edit("Ada") { record ->
                    when (place) {
                        Place.DOG -> record.with(AdultWeight(8_000, 10_000), "bo")
                        Place.WEIGHT ->
                            record.copy(
                                weights =
                                    record.weights.map {
                                        it.copy(
                                            grams = 3_600,
                                            changedAt = now,
                                            changedBy = "bo",
                                        )
                                    },
                            )
                        Place.FOOD ->
                            record.copy(
                                foods =
                                    record.foods.map {
                                        if (it.id ==
                                            "dry"
                                        ) {
                                            it.copy(kcalPerKg = 3_900, updatedAt = now, updatedBy = "bo")
                                        } else {
                                            it
                                        }
                                    },
                            )
                        Place.SHARES -> record.with(FoodMix(listOf(FoodPart("dry", 50), FoodPart("wet", 50))), "bo")
                        Place.START_CHANGE, Place.CHANGE_DAYS ->
                            record.with(
                                changing(FoodChange.Paused("wet", 40)),
                                "bo",
                            )
                        Place.MEALS ->
                            record.with(
                                MealSlots(checkNotNull(record.savedMealSlots).slots.reversed()),
                                "bo",
                            )
                        Place.AMOUNT -> record.with(Amount.Calculated(5), "bo")
                        Place.TREATS -> record.with(TreatShare(10), "bo")
                        Place.ADULT -> record.with(LifeStage.Adult(8_000, Activity.LOW), "bo")
                        else -> record.with(Amount.Calculated(5), "bo")
                    }
                }
        }
        compose.waitForIdle()
    }

    private fun endTheProcess() {
        saved = saved.map { it.writtenAndRead() }
        start()
        restoration.emulateSavedInstanceStateRestore()
        compose.waitUntil(TIMEOUT) { compose.onAllNodes(field()).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun text(
        @StringRes id: Int,
        vararg arguments: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().run {
        if (arguments.isEmpty()) getString(id) else getString(id, *arguments)
    }

    private fun tap(
        @StringRes id: Int,
    ) = compose.onNodeWithText(text(id)).performScrollTo().performClick()

    private fun answer(
        @StringRes id: Int,
    ) = compose.onNodeWithText(text(id)).performClick()

    private fun field(): SemanticsMatcher {
        val label = if (place.of == null) text(place.field) else text(place.field, place.of)
        return hasSetTextAction() and hasText(label)
    }

    private fun type(value: String) = compose.onAllNodes(field())[0].performScrollTo().performTextReplacement(value)

    private fun assertOpen(isOpen: Boolean) =
        assertEquals(isOpen, compose.onAllNodes(field()).fetchSemanticsNodes().isNotEmpty())

    private fun assertAsks(isAsking: Boolean) {
        compose.waitForIdle()
        compose.onAllNodes(hasText(text(R.string.discard_question))).assertCountEquals(if (isAsking) 1 else 0)
    }

    private fun assertTyped() = compose.onAllNodes(field() and hasText(place.typed)).assertCountEquals(1)

    private fun openDialog() = ShadowDialog.getShownDialogs().lastOrNull { it.isShowing } as? ComponentDialog

    private fun onBack(does: OnBackPressedDispatcher.() -> Unit) {
        compose.waitForIdle()
        compose.runOnUiThread {
            (openDialog()?.onBackPressedDispatcher ?: compose.activity.onBackPressedDispatcher)
                .does()
        }
        compose.waitForIdle()
    }

    private fun back() = onBack { onBackPressed() }

    private fun tapOutside() {
        compose.waitForIdle()
        compose.runOnUiThread {
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(0, 0, action, -200f, -200f, 0)
                checkNotNull(openDialog()).dispatchTouchEvent(event)
                event.recycle()
            }
        }
        compose.waitForIdle()
    }

    private val waysOut: List<() -> Unit> =
        if (place.isDialog) {
            listOf(::back, ::tapOutside, { answer(R.string.cancel) })
        } else {
            listOf(::back, { compose.onNodeWithContentDescription(text(R.string.back)).performClick() })
        }

    private val waysToStay: List<() -> Unit> = listOf(::back, ::tapOutside, { answer(R.string.keep_editing) })

    private fun swipeAndLetGo() {
        onBack { dispatchOnBackStarted(BackEventCompat(0f, 900f, 0f, BackEventCompat.EDGE_LEFT)) }
        onBack { dispatchOnBackProgressed(BackEventCompat(400f, 900f, 0.9f, BackEventCompat.EDGE_LEFT)) }
        assertAsks(false)
        assertTyped()
        onBack { dispatchOnBackCancelled() }
        assertAsks(false)
        assertTyped()
    }

    @Test
    fun aFormThatWasNotChangedOrWasChangedBackClosesAtOnce() {
        for (leave in waysOut) {
            leave()
            assertAsks(false)
            assertOpen(false)
            open()
        }
        type(place.typed)
        type(place.shown)
        back()
        assertAsks(false)
        assertOpen(false)
    }

    @Test
    fun whatWasTypedIsKeptUntilSomebodySaysDiscard() {
        val before = Triple(dogs.records.value, meals.stored.value, checks.stored.value)
        type(place.typed)
        swipeAndLetGo()
        for ((index, stay) in waysToStay.withIndex()) {
            waysOut[index % waysOut.size]()
            assertAsks(true)
            stay()
            assertAsks(false)
            assertTyped()
        }
        back()
        answer(R.string.discard)
        assertAsks(false)
        assertOpen(false)
        assertEquals(before, Triple(dogs.records.value, meals.stored.value, checks.stored.value))
        open()
        compose.onAllNodes(field() and hasText(place.typed)).assertCountEquals(0)
        back()
        assertOpen(false)
    }

    @Test
    fun theQuestionComesBackAfterTheAppWasEndedAndTellsWhatSomebodyElseChanges() {
        type(place.typed)
        endTheProcess()
        assertTyped()
        assertAsks(false)
        back()
        assertAsks(true)
        endTheProcess()
        assertAsks(true)
        assertTyped()
        somebodyElseChangesIt()
        assertAsks(true)
        assertTyped()
        val news = place.news
        if (news != null) {
            val said = hasText(text(news).substringBefore("%1"), substring = true)
            compose.onAllNodes(said).assertCountEquals(2)
            endTheProcess()
            compose.waitUntil(TIMEOUT) { compose.onAllNodes(said).fetchSemanticsNodes().size == 2 }
            answer(R.string.keep_editing)
            compose.onAllNodes(said).assertCountEquals(1)
        } else {
            answer(R.string.keep_editing)
        }
        assertTyped()
        type(place.shown)
        back()
        assertAsks(false)
        assertOpen(false)
    }

    companion object {
        private const val TIMEOUT = 5_000L

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun places() = Place.entries.map { arrayOf<Any>(it) }
    }
}
