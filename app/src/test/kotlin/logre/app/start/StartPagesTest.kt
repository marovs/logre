package logre.app.start

import android.content.Context
import android.graphics.drawable.InsetDrawable
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.R
import logre.app.ui.LOGRES_DOG
import logre.app.ui.LoadingPage
import logre.app.ui.LogreTheme
import logre.app.ui.StartLoading
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class StartPagesTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var back: OnBackPressedDispatcher
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun show(page: @Composable () -> Unit) = compose.setContent { LogreTheme { page() } }

    private fun text(
        @StringRes id: Int,
    ) = compose.onNodeWithText(context.getString(id))

    private fun dogs() = compose.onAllNodesWithTag(LOGRES_DOG)

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun bothWaysInAreInSightOnASmallPhone() {
        show { ChooseScreen {} }
        dogs().assertCountEquals(1)
        text(R.string.join_household).assertIsDisplayed()
        text(R.string.found_household).assertIsDisplayed()
    }

    @Test
    fun largeTextGetsTheRoomOfTheDog() {
        RuntimeEnvironment.setFontScale(2f)
        show { ChooseScreen {} }
        dogs().assertCountEquals(0)
    }

    @Test
    fun whoeverHasJoinedGoesOnWithOneTap() {
        var taps = 0
        show { JoinedScreen { taps++ } }
        dogs().assertCountEquals(1)
        text(R.string.joined).assertIsDisplayed()
        text(R.string.go_to_today).performClick()
        assertEquals(1, taps)
    }

    @Test
    fun backAlsoLeadsPastTheWelcome() {
        var taps = 0
        show {
            JoinedScreen { taps++ }
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
        }
        compose.runOnUiThread { back.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, taps)
    }

    @Test
    fun aButtonThatWorksHasTheDogInItAndCannotBeTapped() {
        show { FoundScreen("Ann", null, isWorking = true, {}, {}) }
        text(R.string.found_now).assertIsNotEnabled()
        compose.onAllNodesWithTag(LOGRES_DOG, useUnmergedTree = true).assertCountEquals(1)
    }

    /** 280 dp for the keyboard and 24 for Android's own bar. */
    @Test
    @Config(qualifiers = "+nb-w360dp-h336dp", fontScale = 1.3f)
    fun aFailureIsSeenAndLeavesRoomToCorrectTheCode() = assertFailureLeavesRoom()

    @Test
    @Config(qualifiers = "+nb-w360dp-h336dp", fontScale = 2f)
    fun aFailureLeavesRoomWithTheLargestTextToo() = assertFailureLeavesRoom()

    private fun assertFailureLeavesRoom() {
        var problem by mutableStateOf<Int?>(null)
        show { JoinScreen("Bo", problem, false, { _, _ -> }, {}) }
        val code = compose.onNode(hasSetTextAction() and hasText(context.getString(R.string.invite_code)))
        code.performScrollTo()
        problem = R.string.join_wrong_code
        text(R.string.join_wrong_code).assertIsDisplayed()
        val field = code.performScrollTo().fetchSemanticsNode()
        assertEquals(field.size.height.toFloat(), field.boundsInRoot.height, 1f)
        code.performTextReplacement("ABCD-EFGH-2345")
        code.performScrollTo()
        text(R.string.join_now).performClick()
        text(R.string.join_wrong_code).assertIsDisplayed()
    }

    @Test
    fun aShortStartIsNotKeptWaitingByTheDog() {
        compose.mainClock.autoAdvance = false
        show { StartLoading() }
        compose.mainClock.advanceTimeBy(250)
        dogs().assertCountEquals(0)
        compose.mainClock.advanceTimeBy(150)
        dogs().assertCountEquals(1)
        text(R.string.loading).assertIsDisplayed()
    }

    @Test
    fun aPageThatLoadsShowsTheDogOnlyWhenItLasts() {
        compose.mainClock.autoAdvance = false
        show { LoadingPage() }
        compose.mainClock.advanceTimeBy(250)
        dogs().assertCountEquals(0)
        compose.mainClock.advanceTimeBy(150)
        dogs().assertCountEquals(1)
        text(R.string.loading).assertIsDisplayed()
    }

    /** Android draws the start picture 288 dp wide, in the middle. */
    @Test
    fun theDogStandsWhereTheStartPictureHadIt() {
        val picture = context.getDrawable(R.drawable.start_dog) as InsetDrawable
        picture.setBounds(0, 0, 28_800, 28_800)
        val before = checkNotNull(picture.drawable).bounds
        show { StartLoading(lasts = true) }
        val page = compose.onRoot().getUnclippedBoundsInRoot()
        val dog = compose.onNodeWithTag(LOGRES_DOG).getUnclippedBoundsInRoot()
        val pairs =
            listOf(
                before.width() / 100f to dog.width.value,
                before.height() / 100f to dog.height.value,
                before.left / 100f - 144 to (dog.left - page.width / 2).value,
                before.top / 100f - 144 to (dog.top - page.height / 2).value,
            )
        assertEquals(emptyList<Any>(), pairs.filter { (expected, actual) -> abs(expected - actual) > 1 })
        text(R.string.loading).assertIsDisplayed()
    }
}
