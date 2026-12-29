package logre.app.today

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.R
import logre.app.Samples
import logre.app.recordingActions
import logre.app.ui.LogreTheme
import logre.domain.food.ServedFood
import logre.domain.meal.Meal
import logre.domain.meal.MealEntry
import logre.domain.meal.MealKey
import logre.domain.meal.givenAsPlanned
import logre.domain.meal.mealsOn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** In Norwegian, where the texts are the longest, on phones that are 360 and 411 dp wide. */
@Config(qualifiers = "+nb")
@RunWith(AndroidJUnit4::class)
class MealsOnAPhoneTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 28)
    private val puppy = Samples.puppy(today, ZoneOffset.UTC)
    private var state: TodayState.Ready by mutableStateOf(day())
    private var fontScale by mutableStateOf(1f)
    private var width by mutableIntStateOf(411)

    private fun at(time: String) = Instant.parse("2026-12-28T$time:00Z")

    private fun log(
        slotId: String,
        time: String,
        by: String,
        change: (MealEntry) -> MealEntry = { it },
    ): Meal {
        val key = MealKey(today, slotId)
        val planned = puppy.mealsOn(today, emptyList()).single { it.meal.key == key }
        return Meal(key, listOf(change(planned.givenAsPlanned(by, at(time)))))
    }

    private fun day(
        vararg meals: Meal,
        now: String = "12:40",
        change: ShownDay.() -> ShownDay = { this },
    ) = Samples.ready(puppy, today, meals.toList()) { at(at(now)).change() }.run {
        copy(names = names + ("kari" to "Kari Anne Myhre"), active = active + "kari")
    }

    private fun text(
        @StringRes id: Int,
        vararg arguments: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *arguments)

    private fun show() =
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, HEIGHT.dp)) then
                    DeviceConfigurationOverride.FontScale(fontScale),
            ) { LogreTheme { TodayContent(state, false, recordingActions { }, {}, {}, {}, {}) } }
        }

    private val meals = listOf(R.string.breakfast, R.string.lunch, R.string.dinner)

    private fun givenButton(
        @StringRes meal: Int,
    ) = hasContentDescription(text(R.string.label_and_value, text(meal), text(R.string.mark_given)))

    private fun places(matcher: SemanticsMatcher): List<Offset> =
        compose.onAllNodes(matcher).fetchSemanticsNodes().map { it.positionInRoot }

    /** The names of the meals, and *Given* on those that aren't logged. */
    private fun places(): Map<Int, Pair<Offset, Offset?>> =
        meals.associateWith { meal ->
            val name = hasText(text(meal), substring = true) and isHeading()
            places(name).single() to places(givenButton(meal)).singleOrNull()
        }

    private val skipped = { entry: MealEntry -> entry.copy(state = MealEntry.State.SKIPPED, foods = emptyList()) }
    private val undone = { entry: MealEntry -> entry.copy(deleted = true) }

    private val lunches =
        mapOf(
            "given by Bo" to log("b", "12:10", "bo"),
            "given by me" to log("b", "12:10", "ann"),
            "given by the longest name" to log("b", "22:48", "kari"),
            "given by somebody this phone has no name for" to log("b", "22:48", "new"),
            "undone" to log("b", "12:10", "bo", undone),
            "undone by me" to log("b", "12:10", "ann", undone),
            "undone by two" to
                log(
                    "b",
                    "12:10",
                    "ann",
                    undone,
                ).run { copy(entries = entries + log("b", "12:11", "bo", undone).entries) },
            "undone by me and given by Bo" to
                log("b", "12:10", "ann", undone).run { copy(entries = entries + log("b", "12:11", "bo").entries) },
            "undone by Bo and given by me" to
                log("b", "12:10", "bo", undone).run { copy(entries = entries + log("b", "12:11", "ann").entries) },
            "skipped" to log("b", "12:10", "bo", skipped),
            "skipped by me" to log("b", "22:48", "ann", skipped),
            "corrected to nothing eaten" to log("b", "12:10", "bo") { it.copy(eatenPercent = 0) },
            "corrected to half" to log("b", "12:10", "ann") { it.copy(eatenPercent = 50) },
            "corrected to another person" to log("b", "12:10", "ann") { it.copy(doneBy = "kari") },
            "corrected to one food" to log("b", "12:10", "bo") { it.copy(foods = it.foods.take(1)) },
            "corrected to three foods" to
                log("b", "12:10", "bo") { it.copy(foods = it.foods + ServedFood("more", "More", 5, 3_000)) },
            "unreadable" to log("b", "12:10", "bo").copy(hasUnreadable = true),
        )

    private fun assertLunchMovesNothing() {
        for (toScale in listOf(1f, 1.2f, 2f)) {
            for (toWidth in listOf(360, 411)) {
                fontScale = toScale
                width = toWidth
                val how = "text $toScale, $toWidth dp"
                state = day()
                val before = places()
                assertTrue(how, before.values.all { it.second != null })
                for ((what, lunch) in lunches) {
                    state = day(lunch)
                    val now = places()
                    assertEquals("$what, $how", before.mapValues { it.value.first }, now.mapValues { it.value.first })
                    for (other in listOf(R.string.breakfast, R.string.dinner)) {
                        assertEquals("Given, $what, $how", before.getValue(other), now.getValue(other))
                    }
                    now.getValue(R.string.lunch).second?.let { given ->
                        assertEquals("the same Given, $what, $how", before.getValue(R.string.lunch).second, given)
                    }
                }
                state = day()
                assertEquals("gone again, $how", before, places())
            }
        }
    }

    @Test
    fun nothingMovesWhenAMealIsLoggedUndoneOrCorrectedOnAnotherPhone() {
        show()
        assertLunchMovesNothing()
    }

    @Test
    fun nothingMovesWhenTimePassesAndTheNextMealIsAnother() {
        show()
        for (toScale in listOf(1f, 2f)) {
            for (toWidth in listOf(360, 411)) {
                fontScale = toScale
                width = toWidth
                state = day(now = "05:00")
                val before = places()
                for (now in listOf("08:30", "12:40", "17:30", "23:50")) {
                    state = day(now = now)
                    assertEquals("$now, text $toScale, $toWidth dp", before, places())
                }
            }
        }
    }

    /** Lunch and dinner are the ones that a person could hit by mistake if the status took more room. */
    @Test
    fun nothingMovesWhateverTheStatusSays() {
        val empty = day()
        val states =
            lunches.values.map { day(it) }.flatMap { listOf(it, it.copy(current = false), it.copy(sent = false)) } +
                empty.copy(sent = false, current = false) +
                day(
                    log("a", "07:05", "ann"),
                    log("b", "07:05", "bo").run {
                        copy(
                            entries =
                                entries + log("b", "22:48", "kari").entries,
                        )
                    },
                ).copy(current = false, sent = false)
        show()
        for (toScale in listOf(1f, 2f)) {
            for (toWidth in listOf(360, 411)) {
                fontScale = toScale
                width = toWidth
                state = empty
                val breakfast = places().getValue(R.string.breakfast).first
                for (other in states) {
                    state = other
                    val title = checkNotNull(other.shown).lastFed
                    assertEquals(
                        "$title, $toScale, $toWidth dp",
                        breakfast,
                        places().getValue(R.string.breakfast).first,
                    )
                }
            }
        }
    }

    private fun isOnScreen(node: SemanticsNode): Boolean {
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val whole =
            Rect(
                node.positionInRoot,
                androidx.compose.ui.geometry
                    .Size(node.size.width.toFloat(), node.size.height.toFloat()),
            )
        return whole.top >= screen.top && whole.bottom <= screen.bottom && node.boundsInRoot == whole
    }

    private fun assertOnScreen(
        @StringRes meal: Int,
    ) {
        val node = compose.onNode(givenButton(meal)).fetchSemanticsNode()
        assertTrue("${node.positionInRoot} ${node.size}", isOnScreen(node))
    }

    @Test
    fun allThreeMealsCanBeLoggedWithoutScrolling() {
        show()
        assertOnScreen(R.string.dinner)
        state = day(log("a", "07:05", "bo"), log("b", "12:10", "ann"))
        assertOnScreen(R.string.dinner)
    }

    @Test
    fun theFirstMealCanBeLoggedWithoutScrollingWithTheLargestText() {
        fontScale = 2f
        width = 360
        show()
        assertOnScreen(R.string.breakfast)
    }

    /** TalkBack goes by the index before the place. */
    @Test
    fun theStatusIsReadFirstThenTheMessagesAndThenTheMeals() {
        state = day(log("a", "07:05", "bo"), now = "12:40")
        show()
        compose.onNode(givenButton(R.string.dinner)).performScrollTo()
        val groups =
            compose
                .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.TraversalIndex))
                .fetchSemanticsNodes()
                .filter { it.config.getOrNull(SemanticsProperties.IsTraversalGroup) == true }
                .sortedBy { it.config[SemanticsProperties.TraversalIndex] }
        assertEquals(3, groups.size)
        val (status, messages, all) = groups.map { it.texts() }
        assertEquals(text(R.string.last_fed, "07:05", "Bo"), status.first())
        assertTrue("$status", text(R.string.up_to_date) in status)
        assertTrue("$messages", text(R.string.no_messages) in messages)
        assertTrue("$all", all.first().startsWith(text(R.string.breakfast)))
    }

    private fun SemanticsNode.texts(): List<String> =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + children.flatMap { it.texts() }

    private companion object {
        /** What a phone of 914 dp has left for the page between its own bars and the bar with the parts of the app. */
        const val HEIGHT = 786
    }
}
