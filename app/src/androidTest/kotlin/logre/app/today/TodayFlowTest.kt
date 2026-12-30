package logre.app.today

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import logre.app.LogreApplication
import logre.app.MainActivity
import logre.app.R
import logre.app.Samples
import logre.app.clickWhenStill
import logre.app.data.today
import logre.app.scrollAndClickWhenStill
import logre.app.store
import logre.app.waitUntilConfirmed
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** From a dog without foods to a logged breakfast. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class TodayFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Context>() as LogreApplication
    private val name = "Flow"

    private fun text(
        @StringRes id: Int,
        vararg arguments: Any,
    ) = app.getString(id, *arguments)

    private fun waitFor(text: String) =
        compose.waitUntilAtLeastOneExists(hasText(text, substring = true), TIMEOUT_MILLIS)

    private fun tap(text: String) {
        compose.waitUntilAtLeastOneExists(hasText(text) and isEnabled(), TIMEOUT_MILLIS)
        compose.onNodeWithText(text).performScrollTo().performClick()
    }

    private fun type(
        @StringRes label: Int,
        value: String,
    ) = compose.onNode(hasSetTextAction() and hasText(text(label))).performScrollTo().performTextInput(value)

    private fun addDogWithoutFood() =
        runBlocking {
            val session = app.households.found("Test")
            val puppy = Samples.puppy(app.clock.today(session), session.timeZone, name)
            val bare = puppy.copy(foods = emptyList(), settings = puppy.settings.take(2))
            FirebaseFirestore.getInstance().store(session, bare, app.writes)
        }

    @Test
    fun theClockIsNoFinerThanWhatFirestoreStores() {
        repeat(100) { assertEquals(0, app.clock.instant().nano % 1_000) }
    }

    @Test
    fun aDogWithoutFoodGetsAPlanAndItsBreakfastIsLoggedAndStillThereLater() {
        addDogWithoutFood()
        val breakfast = text(R.string.label_and_value, text(R.string.breakfast), text(R.string.mark_given))
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor(text(R.string.today))
            showDog()
            waitFor(text(R.string.stopped_no_food))
            tap(text(R.string.food_and_meals))
            tap(text(R.string.add_food))
            type(R.string.food_name, "Test food")
            compose.scrollAndClickWhenStill(hasText(text(R.string.dry_food)))
            type(R.string.energy, "380")
            compose.clickWhenStill(hasText(text(R.string.save)))
            waitFor(text(R.string.energy_unit_problem))
            tap(text(R.string.energy_kcal_100, 380, 3_800))
            compose.clickWhenStill(hasText(text(R.string.save)))
            waitFor(text(R.string.food_share, 100))
            tap(text(R.string.choose_meals))
            compose.clickWhenStill(hasText(text(R.string.save)))
            waitFor(text(R.string.change_meals))
            compose.onNodeWithContentDescription(text(R.string.back)).performClick()
            waitFor("Test food")
            compose.onNodeWithContentDescription(breakfast).performScrollTo().performClick()
            waitFor(text(R.string.you))
            app.writes.waitUntilConfirmed(runBlocking { app.sessions.open() })
            compose.waitUntilDoesNotExist(hasText(text(R.string.not_synced)), TIMEOUT_MILLIS)
        }
        assertStoredOnServer()
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor(text(R.string.today))
            showDog()
            waitFor(text(R.string.you))
        }
    }

    /** The bar has the name of the dog too, when it is the only one. */
    private val isInBar = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    /** Other tests in this process may have added older dogs to the same household. */
    private fun showDog() {
        waitFor(name)
        val chip = compose.onAllNodes(hasText(name) and hasClickAction() and !isInBar)
        if (chip.fetchSemanticsNodes().isNotEmpty()) chip[0].performScrollTo().performClick()
    }

    private fun assertStoredOnServer() =
        runBlocking {
            val session = app.sessions.open()
            val meals =
                FirebaseFirestore
                    .getInstance()
                    .collection("households/${session.householdId}/dogs/$name/meals")
                    .get(Source.SERVER)
                    .await()
                    .documents
            val entry = "entries.${session.uid}"
            val meal = meals.single()
            val foods = meal["$entry.foods"] as List<*>
            assertEquals(1, foods.size)
            assertEquals(foods, meal["$entry.planned.foods"])
            assertEquals("breakfast", meal["$entry.planned.slot.usual"])
        }

    private companion object {
        const val TIMEOUT_MILLIS = 20_000L
    }
}
