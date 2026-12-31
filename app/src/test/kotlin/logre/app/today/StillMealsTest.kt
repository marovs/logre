package logre.app.today

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.R
import logre.app.Samples
import logre.app.data.Unsaved
import logre.app.recordingActions
import logre.app.ui.LogreTheme
import logre.app.unsaved.UnsavedBar
import logre.domain.contact.PageState
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.Setting
import logre.domain.dog.Weight
import logre.domain.dog.changeWeight
import logre.domain.dog.decided
import logre.domain.dog.stored
import logre.domain.dog.with
import logre.domain.food.CameLate
import logre.domain.food.DayPlan
import logre.domain.food.PlanChange
import logre.domain.food.recentChanges
import logre.domain.food.served
import logre.domain.meal.Meal
import logre.domain.meal.MealKey
import logre.domain.meal.PoorAppetite
import logre.domain.meal.ShownMeal
import logre.domain.meal.mealsOn
import logre.domain.unsaved.NotedWrite
import logre.domain.unsaved.ToldLog
import logre.domain.unsaved.UnsavedLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

/** Nobody may log another meal than the one they aimed at because something came or went. */
@RunWith(AndroidJUnit4::class)
class StillMealsTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 28)
    private val fedAt = today.atTime(17, 5).toInstant(ZoneOffset.UTC)
    private val puppy = Samples.puppy(today, ZoneOffset.UTC)
    private val later = puppy.dog.createdAt.plusSeconds(86_400)

    private val actions = recordingActions { }
    private var state: TodayPage by mutableStateOf(ready())
    private var refused by mutableStateOf(false)
    private var unsaved by mutableStateOf(Unsaved())

    private fun ready(
        record: DogRecord = puppy,
        meals: List<Meal> = emptyList(),
        change: ShownDay.() -> ShownDay = { this },
    ) = Samples.ready(record, today, meals, change)

    private fun both(
        daysAgo: Long,
        slotId: String = "c",
    ): ShownMeal {
        val key = MealKey(today.minusDays(daysAgo), slotId)
        val meal = Meal(key, listOf(Samples.given("ann", 60, fedAt), Samples.given("bo", 61, fedAt)))
        return puppy.mealsOn(key.date, listOf(meal)).single { it.meal.key == key }
    }

    private val foods = puppy.served((puppy.plan(today) as DayPlan.Calculated).foods)

    private fun changes(count: Int): List<PlanChange> =
        List(count) {
            val setting = Setting("less$it", Amount.Calculated(-10), later, later, updatedBy = "bo")
            PlanChange.BySetting(setting, foods, foods)
        }

    private fun lateChanges(count: Int): TodayPage {
        val late = changes(count)
        val came = CameLate(late.associate { it.id to later.plusSeconds(3 * 86_400) })
        return ready(puppy.copy(cameLate = came)) { copy(changes = late, foodsBefore = foods) }
    }

    private val waiting = puppy.copy(weights = puppy.weights + Weight("low", 3_200, later, later))
    private val stopped = puppy.copy(weights = listOf(puppy.weights.single().copy(grams = 34_700)))
    private val poor = PoorAppetite(3, 3, 10, Amount.Calculated(0), Amount.Calculated(-10))
    private val turnedOne = puppy.copy(dog = puppy.dog.copy(birthDate = today.minusYears(1)))

    private val weighed = puppy.copy(weights = puppy.weights + Weight("new", 3_900, later, later))

    /** Bo says that the newest weight is wrong, which changes the food. */
    private fun refusedWeight(): TodayPage {
        val now = later.plusSeconds(60)
        val refusal = checkNotNull(weighed.changeWeight(weighed.weights.last().decided(false)))
        val record = weighed.with(refusal.stored("bo", now))
        return ready(record) { copy(changes = record.recentChanges(today, now).filter { it.at == now }) }
    }

    /** Bo says no to a weight that waited, which changes no food. */
    private fun saidNo(): TodayPage {
        val now = later.plusSeconds(60)
        val record =
            waiting.with(checkNotNull(waiting.changeWeight(waiting.weights.last().decided(false))).stored("bo", now))
        return ready(record) {
            copy(changes = record.recentChanges(today, now).filterIsInstance<PlanChange.WeightNotUsed>())
        }
    }

    private val unknown = PlanChange.WeightChanged(weighed.weights.last())

    private val allTrips =
        List(4) { Samples.trip("$it", later.plusSeconds(it * 60L), note = "A long note about the trip") }

    private val allTreats =
        List(4) { Samples.treat("$it", later.plusSeconds(it * 60L), note = "A long note about the treat") }

    private val allNaps =
        List(4) { Samples.nap("$it", later.plusSeconds(it * 60L), note = "A long note about the nap") }

    private val allWalks =
        List(4) { Samples.walk("$it", later.plusSeconds(it * 60L), note = "A long note about the walk") }

    private fun trips(count: Int) =
        ready { copy(events = ShownEvents(allTrips.take(count)).at(later.plusSeconds(3_600))) }

    private val messages =
        mapOf(
            "a trip" to trips(1),
            "four trips" to trips(4),
            "a treat" to ready { copy(events = ShownEvents(allTreats.take(1)).at(later.plusSeconds(3_600))) },
            "four treats" to ready { copy(events = ShownEvents(allTreats).at(later.plusSeconds(3_600))) },
            "an open nap" to ready { copy(events = ShownEvents(allNaps.take(1)).at(later.plusSeconds(3_600))) },
            "four open naps" to ready { copy(events = ShownEvents(allNaps).at(later.plusSeconds(3_600))) },
            "a walk" to ready { copy(events = ShownEvents(allWalks.take(1)).at(later.plusSeconds(3_600))) },
            "four walks" to ready { copy(events = ShownEvents(allWalks).at(later.plusSeconds(3_600))) },
            "a nap that hasn't come" to ready { copy(events = ShownEvents(allNaps).at(later.minusSeconds(3_600))) },
            "a trip that hasn't come" to ready { copy(events = ShownEvents(allTrips).at(later.minusSeconds(3_600))) },
            "a refused weight" to refusedWeight(),
            "a no to a weight that waited" to saidNo(),
            "a weight that nobody noted" to ready(weighed) { copy(changes = listOf(unknown)) },
            "a change" to ready { copy(changes = changes(1)) },
            "three changes" to ready { copy(changes = changes(3), foodsBefore = foods) },
            "eight changes that came late" to lateChanges(8),
            "no weight" to ready(puppy.copy(weights = emptyList())),
            "a weight that waits" to ready(waiting),
            "a weight that waits and a change" to ready(waiting) { copy(changes = changes(1)) },
            "a first weight that waits" to ready(stopped),
            "an adult weight to check" to ready { copy(asksAboutAdultWeight = true) },
            "a double log" to ready { copy(unanswered = listOf(both(1))) },
            "two double logs" to ready { copy(unanswered = listOf(both(1), both(3))) },
            "unreadable data" to ready().copy(incomplete = true),
            "poor appetite" to ready { copy(appetite = poor) },
            "everything" to
                ready(waiting) {
                    copy(
                        changes = changes(3),
                        foodsBefore = foods,
                        unanswered = listOf(both(1)),
                        appetite = poor,
                        asksAboutAdultWeight = true,
                    )
                }.copy(incomplete = true, sent = false),
        )

    private val lostMeals =
        listOf("a", "b").map { slot ->
            val write =
                NotedWrite(
                    "households/home/dogs/Test/meals/${today}_$slot",
                    NotedWrite.Kind.PART,
                    mapOf(listOf("date") to "$today", listOf("slotId") to slot),
                )
            ToldLog(UnsavedLog(slot, "ann", "home", later, ZoneOffset.UTC, listOf(write)), ToldLog.Reason.LOST)
        }

    private fun text(
        @StringRes id: Int,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun showOnASmallPhone(fontScale: Float) =
        compose.setContent {
            LogreTheme {
                DeviceConfigurationOverride(
                    DeviceConfigurationOverride.ForcedSize(DpSize(320.dp, 533.dp)) then
                        DeviceConfigurationOverride.FontScale(fontScale),
                ) {
                    Column {
                        Box(Modifier.weight(1f)) { TodayContent(PageState.Ready(state), refused, actions, {}, {}, {}) }
                        UnsavedBar(unsaved, {}, {})
                    }
                }
            }
        }

    private val given get() = compose.onAllNodes(hasText(text(R.string.mark_given)))

    /** Also those outside the screen. */
    private fun places(): List<Offset> = given.fetchSemanticsNodes().take(3).map { it.positionInRoot }

    private fun assertStill(what: String) {
        val places = places()
        assertEquals(3, places.size)
        for ((name, message) in messages) {
            state = message
            assertEquals("$name comes, $what", places, places())
            state = messages.getValue("everything")
            assertEquals("everything comes after $name, $what", places, places())
            state = ready()
            assertEquals("$name has gone, $what", places, places())
        }
        refused = true
        assertEquals("not saved comes, $what", places, places())
        refused = false
        assertEquals("not saved has gone, $what", places, places())
        for (count in listOf(1, 2, 1, 0)) {
            unsaved = Unsaved(lostMeals.take(count))
            assertEquals("$count meals not saved, $what", places, places())
        }
    }

    @Test
    fun noMealMovesWhenAMessageComesOrGoes() {
        showOnASmallPhone(fontScale = 1f)
        assertStill("at the top")
        given.onLast().performScrollTo()
        assertStill("at the last meal")
    }

    @Test
    fun noMealMovesWithLargeText() {
        showOnASmallPhone(fontScale = 2f)
        assertStill("at the top")
        given.onLast().performScrollTo()
        assertStill("at the last meal")
    }

    /** With one food, the text for no amounts is what needs the most room. */
    @Test
    fun noMealMovesWhenTheAmountsOfADogWithOneFoodComeOrGo() {
        val mix = FoodMix(listOf(FoodPart("dry", 100)))
        val settings = puppy.settings.map { if (it.value is FoodMix) Setting(it.id, mix, later, later) else it }
        val dog = puppy.copy(foods = listOf(Samples.dry.copy(name = "Dry")), settings = settings)
        state = ready(dog)
        showOnASmallPhone(fontScale = 2f)
        val places = places()
        state = ready(dog.copy(weights = emptyList()))
        compose.onAllNodes(hasText(text(R.string.no_amounts))).onFirst().assertExists()
        assertEquals(places, places())
        state = ready(dog)
        assertEquals(places, places())
    }

    @Test
    fun noMealMovesWhenTheDogTurnsOne() {
        val notCurrent = ready(turnedOne).copy(contact = Samples.outOfDate)
        state = notCurrent
        showOnASmallPhone(fontScale = 2f)
        val places = places()
        state = ready(turnedOne)
        assertEquals(places, places())
        compose.onNode(hasText(text(R.string.see_adult))).assertExists()
        state = notCurrent
        assertEquals(places, places())
    }

    @Test
    fun noMealMovesWhenTheMessageBeingReadGoesAway() {
        showOnASmallPhone(fontScale = 1f)
        state = ready { copy(changes = changes(1)) }
        compose.onNode(hasText(text(R.string.close))).performScrollTo()
        val places = places()
        state = ready()
        assertEquals(places, places())
    }

    private val sign =
        SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    private fun signSaying(
        @StringRes text: Int,
    ) = compose.onNode(hasText(text(text), substring = true) and hasClickAction() and hasAnyAncestor(sign))

    @Test
    fun aQuestionAboutFeedingIsAlwaysInSightAndOneTapAway() {
        showOnASmallPhone(fontScale = 2f)
        compose.onNode(sign).assertExists()
        given.onLast().performScrollTo()
        state = messages.getValue("everything")
        signSaying(R.string.asks_fed_twice).assertIsDisplayed().performClick()
        compose.onNode(hasText(text(R.string.messages))).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.logged_by_several))).assertIsDisplayed()
    }

    @Test
    fun theQuestionAboutFeedingIsNotCutOffWithLargeText() {
        showOnASmallPhone(fontScale = 2f)
        state = messages.getValue("everything")
        val resources = ApplicationProvider.getApplicationContext<Context>().resources
        val question = hasText(resources.getString(R.string.and_more, text(R.string.asks_fed_twice), 7))
        val layouts = mutableListOf<TextLayoutResult>()
        compose
            .onNode(question and hasAnyAncestor(hasClickAction()), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        assertFalse(layouts.single().hasVisualOverflow)
    }

    @Test
    fun theSignLeadsToTodaysMealThatIsLoggedTwice() {
        showOnASmallPhone(fontScale = 2f)
        state = ready(meals = listOf(both(0).meal))
        signSaying(R.string.asks_fed_twice).assertIsDisplayed().performClick()
        compose.onNode(hasText(text(R.string.logged_by_several))).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.messages))).assertDoesNotExist()
    }

    @Test
    fun theSignSaysThatSomethingWasNotSavedOrHasNoAmounts() {
        showOnASmallPhone(fontScale = 1f)
        state = ready(puppy.copy(weights = emptyList()))
        signSaying(R.string.no_amounts).assertIsDisplayed()
        refused = true
        signSaying(R.string.not_saved_title).assertIsDisplayed().performClick()
        compose.onNode(hasText(text(R.string.not_saved))).assertIsDisplayed()
    }

    @Test
    fun noMealMovesWhenAQuestionAboutAWeightBecomesNewsAndBack() {
        showOnASmallPhone(fontScale = 1f)
        val asks = messages.getValue("a weight that waits")
        state = asks
        compose.onNode(hasText(text(R.string.no_it_is_wrong))).performScrollTo()
        val places = places()
        state = messages.getValue("a no to a weight that waited")
        compose.onNode(hasText(text(R.string.weigh_again))).assertExists()
        assertEquals(places, places())
        state = asks
        assertEquals(places, places())
    }

    private fun assertSignSays(
        text: String,
        state: TodayPage,
    ) {
        this.state = state
        compose.onNode(hasText(text) and hasClickAction() and hasAnyAncestor(sign)).assertIsDisplayed()
    }

    @Test
    fun theSignCountsTheMessages() {
        showOnASmallPhone(fontScale = 1f)
        val resources = ApplicationProvider.getApplicationContext<Context>().resources

        fun count(messages: Int) = resources.getQuantityString(R.plurals.messages_count, messages, messages)
        assertSignSays(count(1), messages.getValue("a change"))
        assertSignSays(count(1), messages.getValue("a no to a weight that waited"))
        assertSignSays(count(1), messages.getValue("a refused weight"))
        assertSignSays(count(1), messages.getValue("a weight that nobody noted"))
        assertSignSays(count(3), messages.getValue("three changes"))
        val weight = text(R.string.weight_needs_answer)
        assertSignSays(weight, messages.getValue("a weight that waits"))
        assertSignSays(weight, messages.getValue("a first weight that waits"))
        val oneNeedsAnswer = resources.getString(R.string.one_needs_answer, count(2))
        assertSignSays(oneNeedsAnswer, messages.getValue("a weight that waits and a change"))
        assertSignSays(count(1), messages.getValue("unreadable data"))
        val question = text(R.string.asks_fed_twice)
        assertSignSays(question, messages.getValue("two double logs"))
        assertSignSays(resources.getString(R.string.and_more, question, 7), messages.getValue("everything"))
    }

    private fun assertSignKeepsItsHeight() {
        var phone by mutableStateOf(320.dp to 1f)
        compose.setContent {
            LogreTheme {
                DeviceConfigurationOverride(
                    DeviceConfigurationOverride.ForcedSize(DpSize(phone.first, 786.dp)) then
                        DeviceConfigurationOverride.FontScale(phone.second),
                ) { TodayContent(PageState.Ready(state), refused, actions, {}, {}, {}) }
            }
        }

        fun height() =
            compose
                .onNode(sign)
                .fetchSemanticsNode()
                .size.height
        val unreadable = ready(meals = listOf(both(0).meal.copy(hasUnreadable = true)))
        for (width in listOf(320.dp, 360.dp, 411.dp)) {
            for (scale in listOf(1f, 1.15f, 1.3f, 1.5f, 1.8f, 2f)) {
                phone = width to scale
                state = ready()
                val height = height()
                for ((name, message) in messages + ("a meal that can't be read" to unreadable)) {
                    state = message
                    assertEquals("$name, $width, text $scale", height, height())
                }
                refused = true
                assertEquals("not saved, $width, text $scale", height, height())
                refused = false
            }
        }
    }

    @Test
    fun theSignIsEquallyHighWhateverItSays() = assertSignKeepsItsHeight()

    @Test
    @Config(qualifiers = "+nb")
    fun theSignIsEquallyHighWhateverItSaysInNorwegian() = assertSignKeepsItsHeight()

    @Test
    fun theSignLeadsToTheQuestionAboutAWeight() {
        showOnASmallPhone(fontScale = 1f)
        state = messages.getValue("a weight that waits and a change")
        compose.onNode(hasClickAction() and hasAnyAncestor(sign)).performClick()
        compose.onNode(hasText(text(R.string.yes_use_it))).assertIsDisplayed()
        compose.onNode(hasText(text(R.string.no_it_is_wrong))).assertIsDisplayed()
    }

    @Test
    fun aNoticeAboutAWeightStandsUnderTheMeals() {
        showOnASmallPhone(fontScale = 1f)
        for ((name, title) in listOf(
            "a refused weight" to R.string.food_changed,
            "a weight that nobody noted" to R.string.a_weight_changed,
        )) {
            state = messages.getValue(name)
            val notice = compose.onNode(hasText(text(title))).fetchSemanticsNode().positionInRoot
            assertTrue(name, notice.y > places().last().y)
        }
    }

    @Test
    fun aDogThatCannotBeReadIsToldAboutOnce() {
        showOnASmallPhone(fontScale = 1f)
        assertSignSays(text(R.string.no_amounts), ready(puppy.copy(hasUnreadable = true)).copy(incomplete = true))
        compose.onNode(hasText(text(R.string.dog_incomplete))).assertExists()
    }

    @Test
    fun whatDecidesTheFoodIsUrgent() {
        fun isUrgent(state: TodayPage) = Messages(state, state.shown!!, isRefused = false).isUrgent
        for (name in listOf(
            "a double log",
            "no weight",
            "a weight that waits",
            "a first weight that waits",
            "unreadable data",
        )) {
            assertTrue(name, isUrgent(messages.getValue(name)))
        }
        for (name in listOf("a change", "poor appetite", "an adult weight to check")) {
            assertFalse(name, isUrgent(messages.getValue(name)))
        }
    }
}
