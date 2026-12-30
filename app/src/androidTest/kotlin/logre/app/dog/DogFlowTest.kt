package logre.app.dog

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import logre.app.clickWhenStill
import logre.app.scrollAndClickWhenStill
import logre.app.waitUntilConfirmed
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Runs in English, like the test device, because the date picker's own texts are looked up by name. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class DogFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Context>() as LogreApplication

    private fun text(
        @StringRes id: Int,
        vararg arguments: Any,
    ) = app.getString(id, *arguments)

    private fun waitFor(text: String) =
        try {
            compose.waitUntilAtLeastOneExists(hasText(text, substring = true), TIMEOUT_MILLIS)
        } catch (e: ComposeTimeoutException) {
            throw AssertionError("Waited for \"$text\", but the screen showed ${shownTexts()}", e)
        }

    private fun shownTexts() =
        compose.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().flatMap { node ->
            node.config
                .getOrNull(SemanticsProperties.Text)
                .orEmpty()
                .map { it.text }
        }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performScrollTo().performClick()
    }

    private fun type(
        @StringRes label: Int,
        value: String,
    ) = compose.onNode(hasSetTextAction() and hasText(text(label))).performScrollTo().performTextInput(value)

    private val isInBar = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun openDogs() {
        compose.waitUntilAtLeastOneExists(isInBar, TIMEOUT_MILLIS)
        compose.onAllNodes(isInBar)[1].performClick()
    }

    private fun log(kilos: String) {
        tap(text(R.string.log_weight))
        compose.onNode(hasSetTextAction() and hasText(text(R.string.weight))).performTextInput(kilos)
        save()
    }

    private fun save() = compose.clickWhenStill(hasText(text(R.string.save)))

    private fun waitForWeightThatSays(status: String) {
        val row = hasText(text(R.string.weight_and_growth))
        compose.onNode(row).performScrollTo()
        compose.clickWhenStill(row)
        waitFor(status)
        compose.onNodeWithContentDescription(text(R.string.back)).performClick()
        waitFor(text(R.string.log_weight))
    }

    @Test
    fun aDogIsAddedToAnEmptyHouseholdAndATypoIsNotTrusted() {
        runBlocking<Unit> { app.households.found("Test") }
        ActivityScenario.launch(MainActivity::class.java).use {
            openDogs()
            waitFor(text(R.string.no_dog_yet))
            tap(text(R.string.add_dog))
            save()
            waitFor(text(R.string.form_has_problems))
            for (problem in listOf(R.string.name_problem, R.string.sex_problem, R.string.weight_problem)) {
                waitFor(text(problem))
            }

            type(R.string.name, "Test")
            val birthDate = text(R.string.label_and_value, text(R.string.birth_date), text(R.string.choose_date))
            compose.scrollAndClickWhenStill(hasText(birthDate))
            compose.clickWhenStill(hasContentDescription("Switch to text input mode"))
            val born = LocalDate.now().minusWeeks(12).format(DateTimeFormatter.ofPattern("MMddyyyy"))
            compose.onNode(hasSetTextAction() and hasText("Date", substring = true)).performTextInput(born)
            compose.clickWhenStill(hasText(text(R.string.ok)))
            compose.scrollAndClickWhenStill(hasText(text(R.string.female)))
            type(R.string.lowest, "7")
            type(R.string.highest, "9.5")
            type(R.string.weight, "3,4")
            save()

            waitFor(text(R.string.food_and_meals))
            waitForWeightThatSays(text(R.string.weight_in_use))
            waitFor(text(R.string.kilos, "3.4") + " at 12 weeks")
            log("37")
            val question = text(R.string.question_gain, text(R.string.kilos, "37.0"), text(R.string.kilos, "3.4"))
            waitFor(question)
            tap(text(R.string.no_it_is_wrong))
            compose.waitUntilDoesNotExist(hasText(question), TIMEOUT_MILLIS)
            waitForWeightThatSays(text(R.string.weight_refused))
            log("3.7")
            waitFor(text(R.string.weight_used_changed, text(R.string.kilos, "3.7"), text(R.string.kilos, "3.4")))
            app.writes.waitUntilConfirmed(runBlocking { app.sessions.open() })
            compose.waitUntilDoesNotExist(hasText(text(R.string.not_synced)), TIMEOUT_MILLIS)
        }
        assertStoredOnServer()
        ActivityScenario.launch(MainActivity::class.java).use {
            openDogs()
            waitFor(text(R.string.kilos, "3.7") + " at 12 weeks")
            compose.onAllNodesWithText(text(R.string.no_dog_yet)).assertCountEquals(0)
        }
    }

    private fun assertStoredOnServer() =
        runBlocking {
            val session = app.sessions.open()
            val dogs = FirebaseFirestore.getInstance().collection("households/${session.householdId}/dogs")
            val dog =
                dogs
                    .get(Source.SERVER)
                    .await()
                    .documents
                    .single { it.getString("name") == "Test" }
            assertEquals("Test", dog.getString("name"))
            val weights =
                dog.reference
                    .collection("weights")
                    .get(Source.SERVER)
                    .await()
                    .documents
            assertEquals(setOf(3_400L, 3_700L, 37_000L), weights.map { it.getLong("grams") }.toSet())
            assertEquals(listOf(37_000L), weights.filter { it.getBoolean("decision.use") == false }.map { it["grams"] })
            val settings =
                dog.reference
                    .collection("settings")
                    .get(Source.SERVER)
                    .await()
            assertEquals(setOf("adultWeight", "lifeStage"), settings.documents.map { it.getString("kind") }.toSet())
        }

    private companion object {
        const val TIMEOUT_MILLIS = 20_000L
    }
}
