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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.R
import logre.app.Samples
import logre.app.recordingActions
import logre.app.ui.LOGRES_DOG
import logre.app.ui.LogreTheme
import logre.domain.contact.Contact
import logre.domain.contact.LastContact
import logre.domain.contact.PageState
import logre.domain.dog.DogRecord
import logre.domain.food.ServedFood
import logre.domain.meal.Meal
import logre.domain.meal.MealEntry
import logre.domain.meal.MealKey
import logre.domain.meal.NeedsAnswer
import logre.domain.meal.givenAsPlanned
import logre.domain.meal.mealsOn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Duration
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
    private val yesterday = today.minusDays(1)
    private val puppy = Samples.puppy(today, ZoneOffset.UTC)
    private var state: TodayPage by mutableStateOf(day())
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
        copy(names = names + ("kari" to "Kari Anne Elisabeth Myhre Solbakken Nordli"), active = active + "kari")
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
            ) { LogreTheme { TodayContent(PageState.Ready(state), false, recordingActions { }, {}, {}, {}) } }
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
            "corrected to a food with a long name" to
                log("b", "12:10", "bo") { it.copy(foods = listOf(ServedFood("long", LONG_FOOD, 385, 3_000))) },
            "corrected to the planned foods and three with long names" to
                log("b", "12:10", "bo") { entry ->
                    entry.copy(foods = entry.foods + List(3) { ServedFood("long$it", LONG_FOOD, 385, 3_000) })
                },
            "skipped and undone" to log("b", "22:48", "bo") { undone(skipped(it)) },
            "unreadable" to log("b", "12:10", "bo").copy(hasUnreadable = true),
        )

    private fun assertLunchMovesNothing() {
        for (toScale in listOf(1f, 1.2f, 1.3f, 1.5f, 2f)) {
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

    private fun household(vararg names: String) =
        day().run { copy(dogs = listOf(puppy.dog) + names.map { puppy.dog.copy(id = it, name = it) }) }

    @Test
    fun nothingMovesWhenAnotherDogNeedsAnAnswer() {
        val households =
            listOf(
                household("Bea"),
                household("Bea", "Cora", "Dina"),
                household("Alexandra-Marie den aller første av Solbakken", "Bea"),
            )
        show()
        for (toScale in listOf(1f, 1.2f, 1.3f, 1.5f, 2f)) {
            for (toWidth in listOf(360, 411)) {
                for (household in households) {
                    fontScale = toScale
                    width = toWidth
                    state = household
                    val how = "${household.dogs.size} dogs, text $toScale, $toWidth dp"
                    val before = places()
                    val others = household.dogs.drop(1).map { it.id }
                    for (asked in listOf(others.take(1), others, others.takeLast(1))) {
                        state = household.copy(needsAnswer = asked.associateWith { NeedsAnswer.entries.toSet() })
                        assertEquals("$asked, $how", before, places())
                        val mark = hasText("trenger\u00A0svar", substring = true) and hasClickAction()
                        compose.onAllNodes(mark).assertCountEquals(asked.size)
                    }
                }
            }
        }
    }

    @Test
    fun aMarkIsReadAloudWithTheDogAndWhatItIsAbout() {
        val any = hasText("trenger\u00A0svar", substring = true) and hasClickAction()

        fun aloud(vararg about: Int) =
            hasContentDescription("Bea: " + about.joinToString(" ") { text(it) }) and hasClickAction()
        state = household("Bea").copy(needsAnswer = mapOf("Test" to setOf(NeedsAnswer.WEIGHT), "Bea" to emptySet()))
        show()
        compose.onAllNodes(any).assertCountEquals(0)
        state = state.copy(needsAnswer = mapOf("Bea" to setOf(NeedsAnswer.WEIGHT, NeedsAnswer.FED_TWICE)))
        compose.onAllNodes(aloud(R.string.asks_fed_twice, R.string.weight_needs_answer)).assertCountEquals(1)
        state = state.copy(needsAnswer = mapOf("Bea" to setOf(NeedsAnswer.WEIGHT)))
        compose.onAllNodes(aloud(R.string.weight_needs_answer)).assertCountEquals(1)
        compose.onAllNodes(any).assertCountEquals(1)
    }

    /** A slow second tap lands there. */
    @Test
    fun noOtherButtonIsEverWhereGivenWas() {
        show()
        for (toScale in (10..20).map { it / 10f }) {
            for (toWidth in listOf(360, 375, 411)) {
                fontScale = toScale
                width = toWidth
                state = day()
                val given = compose.onNode(givenButton(R.string.lunch)).fetchSemanticsNode().place()
                for ((what, lunch) in lunches) {
                    state = day(lunch)
                    val there =
                        compose
                            .onAllNodes(hasClickAction() and !givenButton(R.string.lunch))
                            .fetchSemanticsNodes()
                            .filter { it.place().overlaps(given) }
                            .map { it.config.getOrNull(SemanticsProperties.ContentDescription) }
                    assertEquals("$what, text $toScale, $toWidth dp", emptyList<Any?>(), there)
                }
            }
        }
    }

    /** Whoever sees only a part of what was given can't tell that it differs from the plan. */
    @Test
    fun whatWasGivenIsNeverSqueezedOutOfSight() {
        show()
        for (toScale in listOf(1f, 1.2f, 1.3f, 1.5f, 2f)) {
            for (toWidth in listOf(360, 411)) {
                fontScale = toScale
                width = toWidth
                for ((what, lunch) in lunches) {
                    state = day(lunch)
                    val how = "$what, text $toScale, $toWidth dp"
                    val foods = lunch.entries.singleOrNull()?.foods ?: continue
                    val texts = compose.onAllNodes(hasText("\u00A0g ", substring = true)).fetchSemanticsNodes()
                    for (text in texts) {
                        val lines = text.textLayout()
                        assertTrue(how, lines.run { size.height >= multiParagraph.height.toInt() })
                    }
                    if (foods.size > 2) {
                        val said =
                            compose.onAllNodes(
                                hasText(" til", substring = true) and hasText("+", substring = true),
                            )
                        assertTrue(how, texts.size >= foods.size + 4 || said.fetchSemanticsNodes().size == 1)
                    }
                }
            }
        }
    }

    @Test
    fun logresDogMovesNothingAndCoversNoText() {
        val all = listOf(log("a", "07:05", "bo"), log("b", "12:10", "bo"), log("c", "17:05", "kari"))
        val short = all.dropLast(1) + log("c", "17:05", "bo")
        show()
        for (toScale in listOf(1f, 1.2f, 1.3f, 1.4f, 2f)) {
            for (toWidth in listOf(360, 411)) {
                for (meals in listOf(all, short)) {
                    fontScale = toScale
                    width = toWidth
                    val how = "text $toScale, $toWidth dp"
                    state = day(*meals.toTypedArray(), now = "18:00")
                    val dogs = compose.onAllNodesWithTag(LOGRES_DOG).fetchSemanticsNodes()
                    val expected = toScale <= 1.3f && meals == short
                    if (expected) assertEquals(how, 1, dogs.size)
                    if (toScale > 1.3f) assertEquals(how, 0, dogs.size)
                    val title =
                        checkNotNull(state.shown)
                            .lastFed.entry
                            ?.let { "17:05" }
                            .orEmpty()
                    val fed = compose.onAllNodes(hasText(title, substring = true)).fetchSemanticsNodes().first()
                    val texts = fed.textLayout()
                    val end = fed.positionInRoot.x + texts.getLineRight(0)
                    for (dog in dogs) assertTrue(how, dog.positionInRoot.x >= end)
                    val with = places()
                    state = state.copy(sent = false)
                    assertEquals(how, 0, compose.onAllNodesWithTag(LOGRES_DOG).fetchSemanticsNodes().size)
                    assertEquals(how, with, places())
                }
            }
        }
    }

    private fun yesterdays(
        dog: DogRecord,
        vararg logged: String,
    ) = dog.mealsOn(yesterday, emptyList()).map { shown ->
        val given = listOf(shown.givenAsPlanned("bo", at("00:30")))
        if (shown.meal.key.slotId in logged) shown.copy(meal = shown.meal.copy(entries = given)) else shown
    }

    private fun night(
        vararg logged: String,
        dog: DogRecord = puppy,
    ) = day(now = "01:00") { copy(record = dog, yesterday = yesterdays(dog, *logged), isNight = true) }

    @Test
    fun theMealsStandWhereTheyStoodWhenThePageMovesToTheNextMorning() {
        val names = day().names
        val morning =
            Samples.ready(puppy, today.plusDays(1)) { at(at("06:10").plus(Duration.ofDays(1))) }.run {
                copy(names = names, active = day().active)
            }
        show()
        for (toScale in listOf(1f, 2f)) {
            for (toWidth in listOf(360, 411)) {
                fontScale = toScale
                width = toWidth
                state = day(now = "21:00")
                val before = places()
                state = morning
                assertEquals("text $toScale, $toWidth dp", before, places())
            }
        }
    }

    @Test
    fun todaysMealsStayWhenYesterdaysAreLoggedAtNight() {
        state = night()
        show()

        fun todays() = places(hasText(text(R.string.dinner), substring = true) and isHeading()).last()
        val before = todays()
        for (logged in listOf(arrayOf("a"), arrayOf("a", "b", "c"))) {
            state = night(*logged)
            assertEquals("${logged.size} logged", before, todays())
        }
    }

    @Test
    fun yesterdaysMealsOfOneDogAreNotKeptForAnother() {
        state = night()
        show()
        val other = puppy.copy(dog = puppy.dog.copy(id = "other"))
        state = night("a", "b", "c", dog = other)
        compose.onAllNodesWithText(text(R.string.yesterday)).assertCountEquals(0)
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
        val lasts = listOf("28T22:48", "27T22:48", "26T22:48", "05T09:05").map { Instant.parse("2026-12-$it:00Z") }
        val inMay = LastContact.At(Instant.parse("2026-05-28T22:48:00Z"))
        val contacts =
            (lasts.map { LastContact.At(it) } + inMay + LastContact.Never + LastContact.Unknown)
                .flatMap { listOf(Contact.NotUpToDate(it), Contact.Checking(it)) }
        val states =
            contacts.flatMap { listOf(empty.copy(contact = it), empty.copy(contact = it, sent = false)) } +
                lunches.values
                    .map {
                        day(
                            it,
                        )
                    }.flatMap { listOf(it, it.copy(contact = Samples.outOfDate), it.copy(sent = false)) } +
                empty.copy(sent = false, contact = Samples.outOfDate) +
                day(
                    log("a", "07:05", "ann"),
                    log("b", "07:05", "bo").run {
                        copy(
                            entries =
                                entries + log("b", "22:48", "kari").entries,
                        )
                    },
                ).copy(contact = Samples.outOfDate, sent = false)
        show()
        for (toScale in listOf(1f, 1.3f, 1.5f, 1.8f, 2f)) {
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

    private fun SemanticsNode.place() = Rect(positionInRoot, Size(size.width.toFloat(), size.height.toFloat()))

    private fun SemanticsNode.textLayout(): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        assertEquals(true, config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts))
        return layouts.single()
    }

    private fun isOnScreen(node: SemanticsNode): Boolean {
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val whole = node.place()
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

    /** Somebody with a very long name makes every card higher, so that it doesn't change when they log a meal. */
    @Test
    fun allThreeFitOnANarrowPhoneToo() {
        width = 360

        fun withOrdinaryNames(vararg meals: Meal) = Samples.ready(puppy, today, meals.toList()) { at(at("12:40")) }
        state = withOrdinaryNames()
        show()
        assertOnScreen(R.string.dinner)
        state = withOrdinaryNames(log("a", "07:05", "bo"), log("b", "12:10", "ann"))
        assertOnScreen(R.string.dinner)
    }

    @Test
    fun theFirstMealCanBeLoggedWithoutScrollingWithTheLargestText() {
        fontScale = 2f
        width = 360
        show()
        assertOnScreen(R.string.breakfast)
    }

    /** Here the clock with twelve hours takes more room. */
    @Config(qualifiers = "+en")
    @Test
    fun theFirstMealCanBeLoggedWithoutScrollingWithTheLargestTextInEnglish() {
        state = day().run { copy(names = names - "kari") }
        theFirstMealCanBeLoggedWithoutScrollingWithTheLargestText()
    }

    /** The month ends in a full stop here, and so does the sentence. */
    @Test
    fun theLargestTextStillSaysThatOthersMayHaveFedTheDogAndSinceWhen() {
        fontScale = 2f
        width = 360
        show()
        val says =
            mapOf(
                "28T14:02" to "Andre kan ha gitt mat siden 14:02.",
                "27T14:02" to "Andre kan ha gitt mat siden i går.",
                "26T14:02" to "Andre kan ha gitt mat siden 26. des.",
            )
        for ((last, expected) in says) {
            val since = LastContact.At(Instant.parse("2026-12-$last:00Z"))
            state = day().copy(contact = Contact.NotUpToDate(since))
            compose.onAllNodesWithText(expected).assertCountEquals(1)
            state = state.copy(sent = false)
            compose.onAllNodesWithText("$expected Ikke sendt.").assertCountEquals(1)
        }
        for (last in listOf(LastContact.Never, LastContact.Unknown)) {
            state = day().copy(contact = Contact.NotUpToDate(last))
            compose.onAllNodesWithText("Andre kan ha gitt mat.").assertCountEquals(1)
        }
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
        const val LONG_FOOD = "Grain-free dry food with salmon and potato for large puppies"
    }
}
