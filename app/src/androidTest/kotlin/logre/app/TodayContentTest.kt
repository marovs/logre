package logre.app

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.domain.Meal
import logre.domain.MealKey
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

    private val session = Session("ann", "home", "dog", ZoneOffset.UTC)
    private val meal = Meal(MealKey(LocalDate.of(2026, 12, 28), "dinner"))
    private val ready = TodayState.Ready(session, meal, sent = true, current = true)
    private val warnings =
        listOf(
            R.string.not_synced,
            R.string.not_current,
            R.string.not_saved,
            R.string.cannot_start,
            R.string.access_lost,
        )

    private var state: TodayState by mutableStateOf(ready)
    private var refused by mutableStateOf(false)

    @Before
    fun setUp() = compose.setContent { TodayContent(state, refused, onGiven = {}, onTryAgain = {}, onDogs = {}) }

    private fun assertOnlyWarning(
        @StringRes expected: Int?,
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for (warning in warnings) {
            compose.onAllNodesWithText(context.getString(warning)).assertCountEquals(if (warning == expected) 1 else 0)
        }
    }

    @Test
    fun eachProblemHasItsOwnWarning() {
        assertOnlyWarning(null)
        state = ready.copy(sent = false)
        assertOnlyWarning(R.string.not_synced)
        state = ready.copy(current = false)
        assertOnlyWarning(R.string.not_current)
        state = TodayState.CannotStart
        assertOnlyWarning(R.string.cannot_start)
        state = TodayState.AccessLost
        assertOnlyWarning(R.string.access_lost)
        state = ready
        refused = true
        assertOnlyWarning(R.string.not_saved)
    }
}
