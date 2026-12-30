package logre.app.today

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.toSize
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.R
import logre.app.Samples
import logre.app.data.Unsaved
import logre.app.recordingActions
import logre.app.touch
import logre.app.ui.LocalMillisToReact
import logre.app.ui.LogreTheme
import logre.app.unsaved.UnsavedBar
import logre.domain.contact.Contact
import logre.domain.contact.PageState
import logre.domain.dog.Activity
import logre.domain.dog.Amount
import logre.domain.dog.LifeStage
import logre.domain.dog.Setting
import logre.domain.dog.Weight
import logre.domain.dog.changeWeight
import logre.domain.dog.decided
import logre.domain.dog.stored
import logre.domain.dog.with
import logre.domain.event.Event
import logre.domain.event.EventToLog
import logre.domain.food.PlanChange
import logre.domain.food.recentChanges
import logre.domain.meal.Meal
import logre.domain.meal.MealEntry
import logre.domain.meal.MealKey
import logre.domain.meal.NeedsAnswer
import logre.domain.meal.mealToLog
import logre.domain.meal.mealsOn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** A tap that comes just after something has changed was meant for what was there before. */
@RunWith(AndroidJUnit4::class)
class TapGuardTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 28)
    private val fedAt = today.atTime(17, 5).toInstant(ZoneOffset.UTC)
    private val puppy = Samples.puppy(today, ZoneOffset.UTC)
    private val calls = mutableListOf<String>()
    private val actions = recordingActions { calls += it }

    private var state by mutableStateOf(Samples.ready(puppy, today))
    private var question by mutableStateOf<DayQuestion?>(null)
    private var unsaved by mutableStateOf(Unsaved())
    private var form by mutableStateOf<MealForm?>(null)
    private var trip by mutableStateOf<EventForm?>(null)
    private var treat by mutableStateOf<EventForm?>(null)
    private var nap by mutableStateOf<EventForm?>(null)
    private var exercise by mutableStateOf<EventForm?>(null)
    private var millisToReact by mutableLongStateOf(0)
    private var isInFront = false
    private var isMenuOpen = false
    private var seemsInFront by mutableStateOf<Boolean?>(null)
    private var adultForm by mutableStateOf<AdultForm?>(null)
    private var fontScale by mutableStateOf<Float?>(null)

    private fun text(
        @StringRes id: Int,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun show() {
        compose.setContent {
            LogreTheme {
                val real = LocalWindowInfo.current
                isInFront = real.isWindowFocused
                val window =
                    object : WindowInfo by real {
                        override val isWindowFocused get() = seemsInFront ?: real.isWindowFocused
                    }
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density.density, fontScale ?: density.fontScale),
                    LocalMillisToReact provides millisToReact,
                    LocalWindowInfo provides window,
                ) { Screen() }
            }
        }
        compose.waitUntil(10_000) { isInFront }
    }

    @Composable
    private fun Screen() =
        Column {
            Box(Modifier.weight(1f)) {
                val meal = form
                val adult = adultForm
                when {
                    meal != null -> MealFields(meal, state, { Instant.EPOCH }, { calls += "save" }, {}, {}, {})
                    adult != null -> AdultFormScreen(adult, state, { calls += "save" }, {}, {})
                    else -> {
                        val page = PageState.Ready(state)
                        TodayContent(page, false, actions, {}, {}, {}, question, trip, treat, nap, exercise)
                    }
                }
            }
            UnsavedBar(unsaved, {}, {})
        }

    private val isSheetOpen get() = listOf(trip, treat, nap, exercise).any { it != null }

    private fun nodes(
        @StringRes button: Int,
    ) = compose.onAllNodes(hasText(text(button)))

    private fun place(
        @StringRes button: Int,
        index: Int = 0,
    ): Offset {
        compose.waitForIdle()
        return nodes(button)[index].fetchSemanticsNode().run { positionOnScreen + size.toSize().center }
    }

    /** Makes the [change], and taps the [button] as if no time had passed since. Returns what that did. */
    private fun tapJustAfter(
        @StringRes button: Int,
        index: Int = 0,
        change: () -> Unit,
    ): List<String> {
        compose.waitForIdle()
        SystemClock.sleep(5)
        val before = SystemClock.uptimeMillis()
        change()
        compose.waitForIdle()
        if (question == null && !isSheetOpen && !isMenuOpen) compose.waitUntil(10_000) { isInFront }
        val now = SystemClock.uptimeMillis()
        millisToReact = now - before
        tap(button, index, now)
        return calls.toList().also { calls.clear() }
    }

    private fun tap(
        @StringRes button: Int,
        index: Int,
        at: Long,
    ) {
        compose.waitForIdle()
        compose.touch(place(button, index), at)
    }

    /** The same tap does nothing just after the [change], and what it says when the person has had time to look. */
    private fun assertTooSoon(
        does: String,
        @StringRes button: Int,
        index: Int = 0,
        change: () -> Unit,
    ) {
        assertEquals(emptyList<String>(), tapJustAfter(button, index, change))
        millisToReact = 0
        tap(button, index, SystemClock.uptimeMillis())
        assertEquals(listOf(does), calls)
    }

    private fun given(
        slotId: String,
        vararg people: String,
    ) = Meal(MealKey(today, slotId), people.mapIndexed { index, uid -> Samples.given(uid, 60 + index, fedAt) })

    private fun logged(vararg meals: Meal) = Samples.ready(puppy, today, meals.toList())

    private fun lastNightWithout(vararg slotIds: String) =
        Samples.ready(puppy, today) {
            val missing = puppy.mealsOn(today.minusDays(1), emptyList()).filterNot { it.meal.key.slotId in slotIds }
            copy(yesterday = missing, isNight = true)
        }

    @Test
    fun aMealThatHasTakenThePlaceOfAnother() {
        state = lastNightWithout()
        show()
        assertTooSoon("given b", R.string.mark_given) { state = lastNightWithout("a") }
    }

    @Test
    fun aMealOfTheNextDay() {
        show()
        assertTooSoon("given a", R.string.mark_given) { state = Samples.ready(puppy, today.plusDays(1)) }
    }

    @Test
    fun aMealThatHasJustAppeared() {
        show()
        assertTooSoon("given a", R.string.mark_given) { state = lastNightWithout() }
    }

    @Test
    fun aMealThatStaysAsItIsCanBeLoggedAtOnce() {
        state = lastNightWithout()
        show()
        assertEquals(listOf("given a"), tapJustAfter(R.string.mark_given) { state = lastNightWithout("b") })
    }

    @Test
    fun theQuestionThatComesWhenSomebodyElseLogsTheSameMeal() {
        val mine = given("a", "ann")
        state = logged(mine)
        show()
        assertTooSoon("answer a", R.string.same_meal) {
            state = logged(mine.copy(entries = mine.entries + Samples.given("bo", 61, fedAt)))
        }
    }

    @Test
    fun anotherLogOfAMealThatIsAlreadyAskedAbout() {
        state = logged(given("a", "ann", "bo"))
        show()
        assertTooSoon("answer a", R.string.same_meal) { state = logged(given("a", "ann", "bo", "cy")) }
    }

    /** The meal stays where it is and as high as it was, but the logs change places. */
    @Test
    fun twoLogsThatChangePlacesWhenATimeIsCorrected() {
        val at = Instant.parse("2026-12-28T07:05:00Z")
        val mine = Samples.given("ann", 60, at)
        val other = Samples.given("bo", 61, at.plusSeconds(60))

        fun both(other: MealEntry) = logged(Meal(MealKey(today, "a"), listOf(mine, other)))
        state = both(other)
        show()
        assertTooSoon("undo a", R.string.undo) { state = both(other.copy(at = at.minusSeconds(60))) }
    }

    /** No other meal moves or changes, so a tap on it was meant for it. */
    @Test
    fun aMealIsUntouchedWhenTheOneAboveIsLoggedOrUndone() {
        val breakfast = given("a", "bo")
        val undone = breakfast.copy(entries = breakfast.entries.map { it.copy(deleted = true) })
        val lunch = given("b", "ann")
        state = logged(breakfast, lunch)
        show()
        assertEquals(listOf("undo b"), tapJustAfter(R.string.undo) { state = logged(undone, lunch) })
        state = Samples.ready(puppy, today)
        assertEquals(listOf("given b"), tapJustAfter(R.string.mark_given) { state = logged(breakfast) })
    }

    /** The only card that needs more room than the others. */
    @Test
    fun aMealThatMovesWhenTheOneAboveIsLoggedTwice() {
        val breakfast = given("a", "bo")
        state = logged(breakfast)
        show()
        assertTooSoon("given b", R.string.mark_given) {
            state = logged(breakfast.copy(entries = breakfast.entries + Samples.given("ann", 61, fedAt)))
        }
    }

    private fun tripsAt(vararg trips: Event) =
        Samples.ready(puppy, today) { copy(events = ShownEvents(trips.toList()).at(tripAt.plusSeconds(3_600))) }

    private val tripAt = Instant.parse("2026-12-28T07:05:00Z")

    @Test
    fun anAnswerInTheSheetForATripThatHasJustOpened() {
        show()
        assertTooSoon("log PEE", R.string.pee) {
            val log = EventToLog("trip", before = null, tripAt, "ann", ZoneOffset.UTC)
            trip = EventForm(Samples.ready(puppy, today).session, puppy.dog.id, "Test", log)
        }
    }

    /** Far from the top of the sheet, which is where a guard in the wrong place would miss it. */
    @Test
    fun theLastButtonInTheSheetForATripThatHasJustOpened() {
        show()
        assertTooSoon("openPage", R.string.trip_more) {
            val log = EventToLog("trip", before = null, tripAt, "ann", ZoneOffset.UTC)
            trip = EventForm(Samples.ready(puppy, today).session, puppy.dog.id, "Test", log)
        }
    }

    @Test
    fun anythingInTheSheetForTreatsThatHasJustOpened() {
        state = Samples.ready(puppy, today) { copy(events = ShownEvents(listOf(Samples.treat("old", tripAt)))) }
        show()
        assertTooSoon("openPage", R.string.treat_more) {
            val log = EventToLog("treat", before = null, tripAt, "ann", ZoneOffset.UTC)
            treat = EventForm(Samples.ready(puppy, today).session, puppy.dog.id, "Test", log)
        }
    }

    private fun sheet() =
        EventForm(
            Samples.ready(puppy, today).session,
            puppy.dog.id,
            "Test",
            EventToLog("new", before = null, tripAt, "ann", ZoneOffset.UTC),
        )

    @Test
    fun theSheetForSleepThatHasJustOpened() {
        show()
        assertTooSoon("start", R.string.start_nap) { nap = sheet() }
    }

    @Test
    fun theSheetForActivityThatHasJustOpened() {
        show()
        assertTooSoon("log WALK", R.string.walk) { exercise = sheet() }
    }

    /** Another nap from another phone moves the button that starts one. */
    @Test
    fun theSheetForSleepWhenAnotherNapComes() {
        show()
        nap = sheet()
        assertTooSoon("start", R.string.start_nap) { state = tripsAt(Samples.nap("bos", tripAt)) }
    }

    @Test
    fun undoOfATripThatHasTakenThePlaceOfAnother() {
        val old = Samples.trip("old", tripAt)
        state = tripsAt(old)
        show()
        nodes(R.string.undo)[0].performScrollTo()
        assertTooSoon("undo new", R.string.undo) { state = tripsAt(old, Samples.trip("new", tripAt.plusSeconds(60))) }
    }

    @Test
    fun restoreOfATripThatHasJustBeenUndone() {
        val old = Samples.trip("old", tripAt)
        state = tripsAt(old)
        show()
        nodes(R.string.undo)[0].performScrollTo()
        assertTooSoon("restore old", R.string.restore) { state = tripsAt(old.copy(deletedAt = tripAt)) }
    }

    /** What the menu can restore depends on the logs of others. */
    @Test
    fun aMenuThatChangesWhileItIsOpen() {
        val mine = Samples.given("ann", 60, fedAt).copy(deleted = true)
        val breakfast = given("a", "bo").run { copy(entries = entries + mine) }
        state = logged(breakfast)
        show()
        nodes(R.string.change)[0].performClick()
        isMenuOpen = true
        assertTooSoon("open a", R.string.change_log) {
            state = logged(breakfast.copy(entries = breakfast.entries + mine.copy(by = "kari", doneBy = "kari")))
        }
    }

    /** The second half of a slow double tap, or a tap on a meal that another phone has just logged. */
    @Test
    fun nothingHappensWhereGivenWas() {
        show()
        for (scale in listOf(1f, 1.3f, 1.5f, 2f)) {
            fontScale = scale
            state = Samples.ready(puppy, today)
            compose.waitForIdle()
            val given =
                nodes(
                    R.string.mark_given,
                )[0].fetchSemanticsNode().run { positionOnScreen + size.toSize().center }
            millisToReact = 0
            for (by in listOf("ann", "bo")) {
                state = logged(given("a", by))
                compose.waitForIdle()
                compose.touch(given, SystemClock.uptimeMillis())
                assertEquals("$by, text $scale", emptyList<String>(), calls)
            }
        }
    }

    @Test
    fun theMealsWhenTheHouseholdGetsASecondDog() {
        show()
        val other = Samples.puppy(today, ZoneOffset.UTC, "Other")
        assertTooSoon("given a", R.string.mark_given) { state = state.copy(dogs = state.dogs + other.dog) }
    }

    @Test
    fun theMealsOfAnotherDog() {
        show()
        val other = Samples.puppy(today, ZoneOffset.UTC, "Other")
        assertTooSoon("given a", R.string.mark_given) { state = Samples.ready(other, today) }
    }

    @Test
    fun whatStoodBehindTheBarAtTheBottom() {
        unsaved = Unsaved(isUnreadable = true)
        show()
        assertTooSoon("given a", R.string.mark_given) { unsaved = Unsaved() }
    }

    private fun openForm() =
        puppy.mealToLog(state.shown!!.meals.first(), entry = null, by = "ann", now = Instant.EPOCH).let {
            MealForm(state.session, puppy.dog.id, it, seen = emptySet())
        }

    @Test
    fun theMealsWhenAFormHasClosed() {
        form = openForm()
        show()
        assertTooSoon("given a", R.string.mark_given) { form = null }
    }

    @Test
    fun theFormWhenItHasJustOpened() {
        show()
        assertTooSoon("save", R.string.save) { form = openForm() }
    }

    /** The second half of a double tap must not say yes to a warning that nobody has read. */
    @Test
    fun theFormWhenItWarnsInsteadOfSaving() {
        val entry = Samples.given("bo", 61, fedAt)
        state = logged(Meal(MealKey(today, "a"), listOf(entry)))
        form = openForm()
        show()
        assertTooSoon("save", R.string.log_anyway) { form = form?.copy(seen = setOf(entry.covered)) }
    }

    private fun whichDay() =
        DayQuestion(
            dogId = puppy.dog.id,
            today = puppy.mealsOn(today, emptyList()).first(),
            yesterday = puppy.mealsOn(today.minusDays(1), emptyList()).first(),
            at = Instant.EPOCH,
        )

    @Test
    fun theQuestionAboutWhichDayWhenItHasJustOpened() {
        show()
        assertTooSoon("chooseDay a", R.string.meal_yesterday) { question = whichDay() }
    }

    @Test
    fun theMealsWhenTheQuestionAboutWhichDayHasClosed() {
        show()
        question = whichDay()
        compose.waitUntil(10_000) { !isInFront }
        assertTooSoon("given a", R.string.mark_given) { question = null }
    }

    /** Taps as long after the last change as a person needs, and returns when that was. */
    private fun tapWhenSettled(waitMillis: Long): Long {
        compose.waitForIdle()
        SystemClock.sleep(waitMillis)
        return SystemClock.uptimeMillis().also { tap(R.string.mark_given, 0, it) }
    }

    /** Such as a floating window that lets touches beside it through. */
    @Test
    fun mealsCanBeLoggedAlthoughAnotherAppStaysInFront() {
        show()
        millisToReact = 50
        seemsInFront = false
        tapWhenSettled(100)
        assertEquals(emptyList<String>(), calls)
        tapWhenSettled(100)
        assertEquals(listOf("given a"), calls)
    }

    @Test
    fun theFirstTapIsIgnoredAgainEachTimeSomethingComesInFront() {
        show()
        millisToReact = 50
        seemsInFront = false
        tapWhenSettled(100)
        seemsInFront = true
        compose.waitForIdle()
        seemsInFront = false
        tapWhenSettled(100)
        assertEquals(emptyList<String>(), calls)
    }

    /** The dog after it moves to the right. */
    @Test
    fun anotherDogWhenOneBeforeItIsMarked() {
        val more = listOf("Bea", "Cora").map { puppy.dog.copy(id = it, name = it) }
        val household = Samples.ready(puppy, today).run { copy(dogs = dogs + more) }
        state = household
        show()
        compose.waitForIdle()
        val cora = compose.onNode(hasText("Cora")).fetchSemanticsNode().run { positionOnScreen + size.toSize().center }
        SystemClock.sleep(5)
        val before = SystemClock.uptimeMillis()
        state = household.copy(needsAnswer = mapOf("Bea" to setOf(NeedsAnswer.FED_TWICE)))
        compose.waitForIdle()
        val now = SystemClock.uptimeMillis()
        millisToReact = now - before
        compose.waitForIdle()
        compose.touch(cora, now)
        assertEquals(emptyList<String>(), calls)
        millisToReact = 0
        compose.waitForIdle()
        compose.touch(cora, SystemClock.uptimeMillis())
        assertEquals(1, calls.size)
    }

    @Test
    fun aTapThatHasWaitedBehindOtherWork() {
        show()
        millisToReact = 50
        state = logged(given("a", "bo"))
        compose.waitForIdle()
        SystemClock.sleep(100)
        tap(R.string.mark_given, 0, SystemClock.uptimeMillis() - 5_000)
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun theServerAnsweringKeepsNobodyFromLoggingAtOnce() {
        state = state.copy(sent = false, contact = Samples.outOfDate)
        show()
        assertEquals(
            listOf("given a"),
            tapJustAfter(R.string.mark_given) { state = state.copy(sent = true, contact = Contact.UpToDate) },
        )
    }

    @Test
    fun theAdultFormWhenTheOtherPhoneChangesTheDog() {
        adultForm = AdultForm(state.session, puppy)
        show()
        nodes(R.string.activity_moderate)[0].performScrollTo().performClick()
        assertTooSoon("save", R.string.save) {
            val at = puppy.dog.createdAt.plusSeconds(86_400)
            val adult = Setting("adult", LifeStage.Adult(8_000, Activity.LOW), at, at, updatedBy = "bo")
            state = Samples.ready(puppy.copy(settings = puppy.settings + adult), today)
        }
    }

    private val later = puppy.dog.createdAt.plusSeconds(86_400)

    /** Asks about the last of these weights, with only the [meals] first ones of the day above it. */
    private fun asking(
        vararg grams: Int,
        meals: Int = 0,
    ): TodayPage {
        val low = grams.mapIndexed { index, it -> Weight("low$index", it, later.plusSeconds(index.toLong()), later) }
        val record = puppy.copy(weights = puppy.weights + low)
        return Samples.ready(record, today) { copy(meals = this.meals.take(meals)) }
    }

    /** The question of [asking] after Bo has said no. */
    private fun saidNo(): TodayPage {
        val asked = checkNotNull(asking(3_200).shown).record
        val at = later.plusSeconds(60)
        val no = asked.with(checkNotNull(asked.changeWeight(asked.weights.last().decided(false))).stored("bo", at))
        val told = no.recentChanges(today, at).filterIsInstance<PlanChange.WeightNotUsed>()
        assertEquals(1, told.size)
        return Samples.ready(no, today) { copy(meals = emptyList(), changes = told) }
    }

    private val answers = listOf(R.string.yes_use_it, R.string.no_it_is_wrong)

    @Test
    fun theQuestionAboutAWeightWhenItHasJustCome() {
        show()
        for (answer in answers) {
            state = asking()
            assertTooSoon("answer", answer) { state = asking(3_200) }
            calls.clear()
        }
    }

    @Test
    fun theQuestionAboutAWeightWhenItsFigureChanges() {
        state = asking(3_200)
        show()
        assertTooSoon("answer", R.string.yes_use_it) { state = asking(3_250) }
    }

    /** The second half of a double tap on the first answer. */
    @Test
    fun theNextQuestionAboutAWeightThatComesInTheSamePlace() {
        state = asking(3_200, 3_100)
        show()
        assertTooSoon("answer", R.string.yes_use_it) { state = asking(3_200) }
    }

    @Test
    fun aTouchThatBeganOnAnotherQuestion() {
        state = asking(3_200)
        show()
        val yes = place(R.string.yes_use_it)
        val at = SystemClock.uptimeMillis()
        compose.touch(yes, at, MotionEvent.ACTION_DOWN)
        state = asking(3_250)
        compose.waitForIdle()
        compose.touch(yes, at, MotionEvent.ACTION_UP)
        assertEquals(emptyList<String>(), calls)
        compose.touch(yes, SystemClock.uptimeMillis())
        assertEquals(listOf("answer"), calls)
    }

    /** The second half of a double tap on the no. */
    @Test
    fun undoOfANoThatComesWhereTheQuestionWas() {
        state = asking(3_200)
        show()
        assertTooSoon("undo", R.string.undo) { state = saidNo() }
        calls.clear()
        assertTooSoon("answer", R.string.no_it_is_wrong) { state = asking(3_200) }
    }

    /** Such as when yesterday's meals go away at four in the morning, just as a weight arrives from the other phone. */
    @Test
    fun theQuestionAboutAWeightThatComesWhereAMealWas() {
        show()
        for (answer in answers) {
            state = asking(3_200, meals = 1)
            val there = place(answer)
            state = lastNightWithout()
            compose.waitForIdle()
            val meals = nodes(R.string.mark_given).fetchSemanticsNodes().map { it.positionOnScreen.y }
            assertTrue("$there is among the meals at $meals", there.y in meals.min()..meals.max())
            SystemClock.sleep(5)
            val before = SystemClock.uptimeMillis()
            state = asking(3_200, meals = 1)
            compose.waitForIdle()
            val now = SystemClock.uptimeMillis()
            millisToReact = now - before
            compose.waitForIdle()
            compose.touch(there, now)
            assertEquals(emptyList<String>(), calls)
            millisToReact = 0
            compose.waitForIdle()
            compose.touch(there, SystemClock.uptimeMillis())
            assertEquals(listOf("answer"), calls)
            calls.clear()
        }
    }

    private val changedAt = puppy.dog.createdAt.plusSeconds(86_400)
    private val less = Setting("less", Amount.Calculated(-10), changedAt, changedAt, updatedBy = "bo")

    private fun showsNotice(vararg settings: Setting) {
        val record = puppy.copy(settings = puppy.settings + settings)
        val changes = record.recentChanges(today, changedAt.plusSeconds(60)).filter { it.id.startsWith("less") }
        assertEquals(1, changes.size)
        state = Samples.ready(record, today) { copy(changes = changes, meals = emptyList()) }
    }

    @Test
    fun undoThatBecomesRestoreWhenBothTapIt() {
        showsNotice(less)
        show()
        assertTooSoon("undo", R.string.restore) {
            showsNotice(less.copy(deletedAt = changedAt.plusSeconds(1), updatedAt = changedAt.plusSeconds(1)))
        }
    }

    @Test
    fun undoThatComesBackWhenTheOtherPhoneTakesBackTheSameSetting() {
        val again =
            less.copy(
                id = "again",
                effectiveFrom = changedAt.plusSeconds(1),
                createdAt = changedAt.plusSeconds(1),
            )
        showsNotice(less, again.copy(updatedAt = again.createdAt))
        show()
        assertEquals(0, nodes(R.string.undo).fetchSemanticsNodes().size)
        assertTooSoon("undo", R.string.undo) {
            showsNotice(less, again.copy(deletedAt = changedAt.plusSeconds(2), updatedAt = changedAt.plusSeconds(2)))
        }
    }
}
