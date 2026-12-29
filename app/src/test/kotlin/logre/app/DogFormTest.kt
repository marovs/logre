package logre.app

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.domain.Activity
import logre.domain.AdultWeight
import logre.domain.DogRecord
import logre.domain.LifeStage
import logre.domain.with
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class DogFormTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 28)
    private val adult = Samples.puppy(today, ZoneOffset.UTC).with(LifeStage.Adult(8_000, Activity.MODERATE))
    private var now by mutableStateOf<DogRecord?>(adult)
    private var tries = 0
    private var saves = 0

    private fun text(
        @StringRes id: Int,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun assertShown(
        @StringRes text: Int,
        times: Int,
    ) = compose.onAllNodesWithText(text(text)).assertCountEquals(times)

    @Before
    fun setUp() {
        val form = DogForm(Session("ann", "home", ZoneOffset.UTC), today, adult)
        compose.setContent { DogFormScreen(form, now, today, { _, _ -> saves++ }, { tries++ }, {}) }
    }

    @Test
    fun aChangeOfActivitySaysThatItReplacesTheTargetSomebodyElseSaved() {
        now = adult.with(LifeStage.Adult(7_000, Activity.MODERATE))
        assertShown(R.string.only_yours_saved, 1)
        compose.onNodeWithText(text(R.string.activity_low)).performScrollTo().performClick()
        assertShown(R.string.only_yours_saved, 0)
        assertShown(R.string.save_again, 1)
    }

    @Test
    fun aChangeOfTheHighestSaysThatItReplacesTheRangeSomebodyElseSaved() {
        now = adult.with(AdultWeight(8_000, 10_000))
        assertShown(R.string.only_yours_saved, 1)
        val highest = hasSetTextAction() and hasText(text(R.string.highest))
        compose.onNode(highest).performScrollTo().performTextReplacement("9.5")
        assertShown(R.string.only_yours_saved, 0)
        assertShown(R.string.save_again, 1)
    }

    @Test
    fun aTargetFarFromTheExpectedWeightIsAskedAboutBeforeItIsSaved() {
        assertShown(R.string.target_is_meant, 0)
        val target = hasSetTextAction() and hasText(text(R.string.target_weight))
        compose.onNode(target).performScrollTo().performTextReplacement("80")
        compose.onNodeWithText(text(R.string.save)).performScrollTo().performClick()
        assertEquals(0, saves)
        compose.onNodeWithText(text(R.string.target_is_meant)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.save)).performScrollTo().performClick()
        assertEquals(1, saves)
        compose.onNode(target).performScrollTo().performTextReplacement("8.5")
        assertShown(R.string.target_is_meant, 0)
    }

    @Test
    fun theFormSaysWhyNothingCanBeSavedYet() {
        assertShown(R.string.cannot_save_yet, 0)
        compose.onNodeWithText(text(R.string.save)).performScrollTo().assertIsEnabled()
        now = null
        assertShown(R.string.cannot_save_yet, 1)
        compose.onNodeWithText(text(R.string.save)).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.try_again)).performScrollTo().performClick()
        assertEquals(1, tries)
    }
}
