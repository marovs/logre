package logre.app

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.domain.DogRecord
import logre.domain.FoodMix
import logre.domain.Meal
import logre.domain.MealEntry
import logre.domain.MealKey
import logre.domain.ShownMeal
import logre.domain.Weight
import logre.domain.mealsOn
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class TodayContentTest {
    @get:Rule
    val compose = createComposeRule()

    private val session = Session("ann", "home", ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 12, 28)
    private val puppy = Samples.puppy(today, ZoneOffset.UTC)
    private val calls = mutableListOf<String>()

    private fun ready(
        record: DogRecord = puppy,
        meals: List<Meal> = emptyList(),
    ): TodayState.Ready {
        val plan = record.plan(today)
        return TodayState.Ready(
            session = session,
            dogs = listOf(record.dog),
            shown = ShownDay(record, today, plan, record.mealsOn(today, meals, plan)),
            names = mapOf("ann" to "Ann", "bo" to "Bo"),
            sent = true,
            current = true,
            incomplete = false,
        )
    }

    private val actions =
        object : TodayActions {
            override fun tryAgain() = record("again")

            override fun select(dogId: String) = record("select $dogId")

            override fun given(
                dogId: String,
                shown: ShownMeal,
            ) = record("given ${shown.meal.key.slotId}")

            override fun undo(
                dogId: String,
                shown: ShownMeal,
                entry: MealEntry,
            ) = record("undo ${shown.meal.key.slotId} ${entry.by}")

            private fun record(call: String) {
                calls += call
            }
        }

    private var state: TodayState by mutableStateOf(ready())
    private var refused by mutableStateOf(false)

    @Before
    fun setUp() =
        compose.setContent {
            TodayContent(
                state = state,
                refused = refused,
                actions = actions,
                onDogs = { calls += "dogs $it" },
                onFood = { calls += "food $it" },
            )
        }

    private fun text(
        @StringRes id: Int,
        vararg arguments: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *arguments)

    private fun assertShown(
        text: String,
        count: Int = 1,
    ) = compose.onAllNodesWithText(text, substring = true).assertCountEquals(count)

    private fun assertGramsShown(count: Int) = assertShown("\u00A0g ", count)

    private fun assertOnlyWarning(
        @StringRes expected: Int?,
    ) {
        val warnings =
            listOf(
                R.string.not_synced,
                R.string.not_current,
                R.string.not_saved,
                R.string.dog_incomplete,
                R.string.cannot_start,
                R.string.access_lost,
            )
        for (warning in warnings) assertShown(text(warning), if (warning == expected) 1 else 0)
    }

    private fun logged(vararg people: String) =
        Meal(MealKey(today, "c"), people.mapIndexed { index, uid -> Samples.given(uid, 60 + index) })

    @Test
    fun eachProblemHasItsOwnWarning() {
        assertOnlyWarning(null)
        state = ready().copy(sent = false)
        assertOnlyWarning(R.string.not_synced)
        state = ready().copy(current = false)
        assertOnlyWarning(R.string.not_current)
        state = ready().copy(incomplete = true)
        assertOnlyWarning(R.string.dog_incomplete)
        state = TodayState.CannotStart
        assertOnlyWarning(R.string.cannot_start)
        state = TodayState.AccessLost
        assertOnlyWarning(R.string.access_lost)
        state = ready()
        refused = true
        assertOnlyWarning(R.string.not_saved)
    }

    @Test
    fun everyMealShowsItsOwnGramsAndIsLoggedByItself() {
        for (food in ready().shown!!.meals.flatMap { it.planned!!.foods }) {
            compose
                .onAllNodes(hasText(text(R.string.grams_of, food.grams, food.name)))
                .assertCountEquals(1)
        }
        val lunch = text(R.string.label_and_value, text(R.string.lunch), text(R.string.mark_given))
        compose.onNodeWithContentDescription(lunch).performScrollTo().performClick()
        assertEquals(listOf("given b"), calls)
    }

    @Test
    fun withoutAPlanNoGramsAreShownAndTheReasonIs() {
        assertGramsShown(6)
        state = ready(puppy.copy(weights = emptyList()))
        assertShown(text(R.string.stopped_no_weight))
        assertGramsShown(0)
        assertShown(text(R.string.not_given_yet), 3)
        assertShown(text(R.string.why_this_much), 0)
        state = ready(puppy.copy(foods = emptyList(), settings = puppy.settings.take(2)))
        assertShown(text(R.string.stopped_no_food))
        assertShown(text(R.string.stopped_no_meals))
    }

    @Test
    fun whatIsMissingFromThePhoneIsNotCalledMissing() {
        val bare = ready(puppy.copy(foods = emptyList(), weights = emptyList(), settings = emptyList()))
        state = bare.copy(current = false)
        assertShown(text(R.string.dog_not_here))
        for (advice in listOf(R.string.stopped_no_food, R.string.stopped_no_meals, R.string.settings_missing)) {
            assertShown(text(advice), 0)
        }
    }

    @Test
    fun aWeightThatWaitsForAnAnswerIsToldAboutWhileTheOldGramsStillShow() {
        assertShown(text(R.string.stopped_weight_question), 0)
        val now = puppy.dog.createdAt.plusSeconds(86_400)
        state = ready(puppy.copy(weights = puppy.weights + Weight("low", 3_200, now, now)))
        assertShown(text(R.string.stopped_weight_question))
        assertGramsShown(6)
        compose.onNodeWithText(text(R.string.open_dog, puppy.dog.name)).performScrollTo().performClick()
        assertEquals(listOf("dogs ${puppy.dog.id}"), calls)
    }

    @Test
    fun aWeightThatWaitsForAnAnswerIsToldAboutAlsoWhenThereIsNoFoodYet() {
        val now = puppy.dog.createdAt.plusSeconds(86_400)
        val waiting = puppy.copy(weights = puppy.weights + Weight("low", 3_200, now, now))
        state = ready(waiting.copy(settings = waiting.settings.filterNot { it.value is FoodMix }))
        assertShown(text(R.string.stopped_no_food))
        assertShown(text(R.string.stopped_weight_question))
        assertShown(text(R.string.open_dog, puppy.dog.name))
    }

    @Test
    fun dataThisVersionCannotReadGivesNoGrams() {
        state = ready(puppy.copy(hasUnreadable = true)).copy(incomplete = true)
        assertGramsShown(0)
    }

    @Test
    fun aLoggedMealSaysWhoGaveItAndHowMuch() {
        state = ready(meals = listOf(logged("bo")))
        assertShown(text(R.string.grams_of, 60, "Dry test"))
        assertShown("Bo")
        assertShown(text(R.string.undo), 0)
        state = ready(meals = listOf(logged("ann")))
        assertShown(text(R.string.you))
        compose.onNodeWithText(text(R.string.undo)).performScrollTo().performClick()
        assertEquals(listOf("undo c ann"), calls)
    }

    @Test
    fun aMealLoggedByTwoSaysSoAndShowsBoth() {
        state = ready(meals = listOf(logged("ann", "bo")))
        assertShown(text(R.string.logged_by_several))
        assertShown(text(R.string.grams_of, 60, "Dry test"))
        assertShown(text(R.string.grams_of, 61, "Dry test"))
    }

    @Test
    fun theReasonsForTheAmountCanBeRead() {
        compose.onNodeWithText(text(R.string.why_this_much)).performScrollTo().performClick()
        assertShown(text(R.string.why_source))
        assertShown(text(R.string.why_meal, text(R.string.lunch), 35))
    }
}
