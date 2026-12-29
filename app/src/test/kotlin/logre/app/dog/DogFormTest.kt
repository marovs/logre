package logre.app.dog

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.R
import logre.app.Samples
import logre.app.data.Session
import logre.app.ui.LogreTheme
import logre.domain.dog.Activity
import logre.domain.dog.AdultWeight
import logre.domain.dog.DogRecord
import logre.domain.dog.LifeStage
import logre.domain.dog.Setting
import logre.domain.dog.SettingValue
import logre.domain.food.with
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@RunWith(AndroidJUnit4::class)
class DogFormTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 28)
    private val adult = Samples.puppy(today, ZoneOffset.UTC).with(LifeStage.Adult(8_000, Activity.MODERATE))
    private var now by mutableStateOf<DogRecord?>(adult)
    private val later = Instant.parse("2026-12-28T17:00:00Z")
    private var tries = 0
    private var saves = 0
    private var closes = 0
    private var warns = false
    private var form by mutableStateOf(DogForm(Session("ann", "home", ZoneOffset.UTC), today, adult))
    private var canSave by mutableStateOf(true)

    private fun text(
        @StringRes id: Int,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun DogRecord.changed(
        value: SettingValue,
        by: String,
    ) = copy(settings = settings + Setting("new", value, later, later, updatedBy = by))

    private fun assertShown(
        @StringRes text: Int,
        times: Int,
    ) = compose.onAllNodesWithText(text(text)).assertCountEquals(times)

    private fun save() {
        saves++
        if (warns) form = form.copy(seen = now)
    }

    @Before
    fun setUp() {
        compose.setContent {
            LogreTheme {
                key(
                    form.id,
                ) { DogFormScreen(form, now, today, canSave, { _, _ -> save() }, { tries++ }, { closes++ }) }
            }
        }
    }

    @Test
    fun aChangeOfActivitySaysThatItReplacesTheTargetSomebodyElseSaved() {
        now = adult.changed(LifeStage.Adult(7_000, Activity.MODERATE), by = "bo")
        assertShown(R.string.only_yours_saved, 1)
        compose.onNodeWithText(text(R.string.activity_low)).performScrollTo().performClick()
        assertShown(R.string.only_yours_saved, 0)
        assertShown(R.string.save_again, 1)
    }

    @Test
    fun aChangeOfTheHighestSaysThatItReplacesTheRangeSomebodyElseSaved() {
        now = adult.changed(AdultWeight(8_000, 10_000), by = "bo")
        assertShown(R.string.only_yours_saved, 1)
        val highest = hasSetTextAction() and hasText(text(R.string.highest))
        compose.onNode(highest).performScrollTo().performTextReplacement("9.5")
        assertShown(R.string.only_yours_saved, 0)
        assertShown(R.string.save_again, 1)
    }

    @Test
    fun aBirthDateThatSomebodyElseChangedUnderMyWaitingChangeIsSaidToBeTheirs() {
        now = adult.copy(dog = adult.dog.copy(birthDate = adult.dog.birthDate.minusDays(20)))

        fun shown(
            @StringRes id: Int,
        ) = compose.onAllNodesWithText(text(id).substringBefore("%1"), substring = true)
        shown(R.string.changed_meanwhile).assertCountEquals(1)
        shown(R.string.earlier_not_saved).assertCountEquals(0)
        assertShown(R.string.only_yours_saved, 1)
    }

    @Test
    fun aTargetFarFromTheExpectedWeightIsAskedAboutBeforeItIsSaved() {
        assertShown(R.string.target_is_meant, 0)
        val target = hasSetTextAction() and hasText(text(R.string.target_weight))
        compose.onNode(target).performScrollTo().performTextReplacement("80")
        compose.onNodeWithText(text(R.string.save)).performClick()
        assertEquals(0, saves)
        compose.onNodeWithText(text(R.string.target_is_meant)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.save)).performClick()
        assertEquals(1, saves)
        compose.onNode(target).performScrollTo().performTextReplacement("8.5")
        assertShown(R.string.target_is_meant, 0)
    }

    @Test
    @Config(qualifiers = "w360dp-h480dp")
    fun aQuestionAboutTheTargetIsSeenWhenItStopsSaving() {
        val target = hasSetTextAction() and hasText(text(R.string.target_weight))
        compose.onNode(target).performScrollTo().performTextReplacement("80")
        compose.onNode(hasSetTextAction() and hasText(text(R.string.name))).performScrollTo()
        compose.onNodeWithText(text(R.string.save)).performClick()
        compose.onNodeWithText(text(R.string.target_is_meant)).assertIsDisplayed()
        compose
            .onNodeWithText(
                text(R.string.target_unexpected).substringAfter("%2\$s"),
                substring = true,
            ).assertIsDisplayed()
        assertEquals(0, saves)
    }

    /** Saving without a change also answers the question about the range, so a new range stops that too. */
    @Test
    @Config(qualifiers = "w360dp-h480dp")
    fun aRangeThatStopsAReviewIsSeen() {
        form = form.copy(reviewsAdultWeight = true, id = "review")
        now = adult.changed(AdultWeight(8_000, 10_000), by = "bo")
        warns = true
        compose.onNode(hasSetTextAction() and hasText(text(R.string.name))).performScrollTo()
        compose.onNodeWithText(text(R.string.save)).performClick()
        compose.onNodeWithText(text(R.string.save_anyway)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.only_yours_saved)).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h480dp")
    fun aMistakeIsGoneToAlsoAfterAWarning() {
        now = adult.changed(AdultWeight(8_000, 10_000), by = "bo")
        form = form.copy(seen = now, id = "warned")
        compose
            .onNode(
                hasSetTextAction() and hasText(text(R.string.highest)),
            ).performScrollTo()
            .performTextReplacement("9.5")
        val target = hasSetTextAction() and hasText(text(R.string.target_weight))
        compose.onNode(target).performScrollTo().performTextReplacement("")
        compose.onNodeWithText(text(R.string.save)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.save_anyway)).performClick()
        compose.onNodeWithText(text(R.string.target_weight_problem), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun whatTheFormNoLongerShowsIsNotAskedAbout() {
        val puppy = Samples.puppy(today, ZoneOffset.UTC)
        form = form.copy(before = puppy, id = "puppy")
        now = puppy
        val label = text(R.string.birth_date)

        fun choose(date: LocalDate) {
            compose.onNode(hasText("$label:", substring = true)).performScrollTo().performClick()
            compose.onNodeWithContentDescription("Switch to text input mode").performClick()
            val typed = date.format(DateTimeFormatter.ofPattern("MMddyyyy"))
            compose.onNode(hasSetTextAction() and hasText("Date", substring = true)).performTextReplacement(typed)
            compose.onNodeWithText(text(R.string.ok)).performClick()
        }
        choose(today.minusYears(2))
        val target = hasSetTextAction() and hasText(text(R.string.target_weight))
        compose.onNode(target).performScrollTo().performTextReplacement("8.5")
        choose(puppy.dog.birthDate)
        compose.onAllNodes(target).assertCountEquals(0)
        compose.onNodeWithContentDescription(text(R.string.back)).performClick()
        assertShown(R.string.discard_question, 0)
        assertEquals(1, closes)
    }

    @Test
    fun theFormSaysWhyNothingCanBeSavedYet() {
        assertShown(R.string.cannot_save_yet, 0)
        compose.onNodeWithText(text(R.string.save)).assertIsEnabled()
        now = null
        canSave = false
        assertShown(R.string.cannot_save_yet, 1)
        compose.onNodeWithText(text(R.string.save)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.try_again)).performClick()
        assertEquals(1, tries)
        form = form.copy(before = null)
        assertShown(R.string.cannot_save_yet, 0)
        assertShown(R.string.cannot_add_yet, 1)
    }
}
