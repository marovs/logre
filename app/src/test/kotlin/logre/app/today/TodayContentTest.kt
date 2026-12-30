package logre.app.today

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.R
import logre.app.Samples
import logre.app.recordingActions
import logre.app.ui.LOGRES_DOG
import logre.app.ui.LogreTheme
import logre.app.ui.day
import logre.app.ui.time
import logre.domain.contact.Contact
import logre.domain.contact.PageState
import logre.domain.dog.AdultWeight
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.Setting
import logre.domain.dog.Weight
import logre.domain.dog.WeightQuestion
import logre.domain.dog.answer
import logre.domain.dog.changeWeight
import logre.domain.dog.decided
import logre.domain.dog.stored
import logre.domain.dog.weightQuestion
import logre.domain.dog.with
import logre.domain.food.CameLate
import logre.domain.food.DayPlan
import logre.domain.food.PlanChange
import logre.domain.food.recentChanges
import logre.domain.food.served
import logre.domain.meal.Meal
import logre.domain.meal.MealEntry
import logre.domain.meal.MealKey
import logre.domain.meal.MealStatus
import logre.domain.meal.NoLessFood
import logre.domain.meal.PoorAppetite
import logre.domain.meal.Resolution
import logre.domain.meal.ShownMeal
import logre.domain.meal.answered
import logre.domain.meal.mealsOn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class TodayContentTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 28)
    private val fedAt = today.atTime(17, 5).toInstant(ZoneOffset.UTC)
    private val puppy = Samples.puppy(today, ZoneOffset.UTC)
    private val calls = mutableListOf<String>()

    private fun ready(
        record: DogRecord = puppy,
        meals: List<Meal> = emptyList(),
    ) = Samples.ready(record, today, meals)

    private val actions =
        object : TodayActions {
            override val trips = recordingActions { record(it) }.trips
            override val treats = recordingActions { record(it) }.treats
            override val naps = recordingActions { record(it) }.naps
            override val exercises = recordingActions { record(it) }.exercises

            override fun tryAgain() = record("again")

            override fun select(dogId: String) = record("select $dogId")

            override fun given(
                dogId: String,
                shown: ShownMeal,
            ) = record("given ${shown.meal.key.slotId}")

            override fun undo(
                dogId: String,
                shown: ShownMeal,
                entry: MealEntry,
            ) = record("undo ${shown.meal.key.slotId} ${entry.by}")

            override fun restore(
                dogId: String,
                shown: ShownMeal,
                entry: MealEntry,
            ) = record("restore ${shown.meal.key.slotId} ${entry.by}")

            override fun open(
                dogId: String,
                shown: ShownMeal,
                entry: MealEntry?,
            ) = record("open ${shown.meal.key.date} ${shown.meal.key.slotId} ${entry?.by}")

            override fun chooseDay(meal: ShownMeal?) = record("day ${meal?.meal?.key?.date}")

            override fun eaten(
                dogId: String,
                shown: ShownMeal,
                entry: MealEntry,
                percent: Int?,
            ) = record("eaten ${entry.by} $percent")

            override fun answer(
                dogId: String,
                shown: ShownMeal,
                answer: Resolution.Answer?,
            ) = record("answer $answer")

            override fun undo(
                dogId: String,
                change: PlanChange,
            ) = record("undo change")

            override fun close(change: PlanChange) = record("close change")

            override fun answer(
                dogId: String,
                appetite: PoorAppetite,
                accept: Boolean,
            ) = record("amount $accept")

            override fun answer(
                dogId: String,
                question: WeightQuestion,
                use: Boolean,
            ) = record("${question.weightId} $use")

            override fun openAdultForm(dogId: String) = record("adult")

            private fun record(call: String) {
                calls += call
            }
        }

    private var state: TodayPage by mutableStateOf(ready())
    private var failure: PageState<Nothing>? by mutableStateOf(null)
    private var refused by mutableStateOf(false)
    private var question by mutableStateOf<DayQuestion?>(null)

    @Before
    fun setUp() =
        compose.setContent {
            LogreTheme {
                TodayContent(
                    state = failure ?: PageState.Ready(state),
                    refused = refused,
                    actions = actions,
                    onDogs = { calls += "dogs $it" },
                    onFood = { calls += "food $it" },
                    onJoin = { calls += "join" },
                    question = question,
                )
            }
        }

    private fun text(
        @StringRes id: Int,
        vararg arguments: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *arguments)

    private fun madeByBo(at: Instant = justNow): String {
        val made = at.atZone(puppy.householdZone)
        return text(R.string.changed_by, "Bo", day(made.toLocalDate()), time(made.toLocalTime()))
    }

    private fun assertShown(
        text: String,
        count: Int = 1,
    ) = compose.onAllNodesWithText(text, substring = true).assertCountEquals(count)

    private fun assertGramsShown(count: Int) = assertShown("\u00A0g ", count)

    private fun assertOnlyWarning(
        @StringRes expected: Int?,
    ) {
        val warnings =
            listOf(
                R.string.not_synced,
                R.string.others_may_have_fed,
                R.string.not_saved,
                R.string.dog_incomplete,
                R.string.cannot_start,
                R.string.access_lost,
                R.string.no_storage,
            )
        for (warning in warnings) assertShown(text(warning), if (warning == expected) 1 else 0)
    }

    /** On the card, and not in what is said about the last meal. */
    private fun assertLoggedBy(name: String) {
        val given = text(R.string.given_at_by, "", "").substringBefore(" ")
        compose.onNode(hasText("$given ", substring = true) and hasText(name, substring = true)).assertExists()
    }

    private fun logged(vararg people: String) =
        Meal(MealKey(today, "c"), people.mapIndexed { index, uid -> Samples.given(uid, 60 + index, fedAt) })

    @Test
    fun aLogCarriesTheNameOfSomeoneWhoHasBeenRemoved() {
        val ready = ready(meals = listOf(logged("rae")))
        state = ready.copy(names = ready.names + ("rae" to "Rae"))
        assertLoggedBy("Rae")
    }

    @Test
    fun eachProblemHasItsOwnWarning() {
        assertOnlyWarning(null)
        state = ready().copy(sent = false)
        assertOnlyWarning(R.string.not_synced)
        state = ready().copy(contact = Samples.outOfDate)
        assertOnlyWarning(R.string.others_may_have_fed)
        state = ready().copy(incomplete = true)
        assertOnlyWarning(R.string.dog_incomplete)
        failure = PageState.CannotStart
        assertOnlyWarning(R.string.cannot_start)
        failure = PageState.AccessLost
        assertOnlyWarning(R.string.access_lost)
        compose.onNodeWithText(text(R.string.have_invite)).performClick()
        assertEquals(listOf("join"), calls)
        failure = PageState.NoStorage
        assertOnlyWarning(R.string.no_storage)
        failure = null
        state = ready()
        refused = true
        assertOnlyWarning(R.string.not_saved)
    }

    /** A person who is about to log breakfast must not log lunch because the server answered. */
    @Test
    fun noMealMovesWhenTheServerAnswers() {
        val poor = PoorAppetite(3, 3, 10, Amount.Calculated(0), Amount.Calculated(-10))
        val turnedOne = puppy.copy(dog = puppy.dog.copy(birthDate = today.minusYears(1)))
        val answered = ready(turnedOne).run { copy(shown = shown?.copy(appetite = poor)) }

        fun places() =
            compose
                .onAllNodesWithText(text(R.string.mark_given))
                .fetchSemanticsNodes()
                .map { it.positionInRoot }
        state = answered
        val places = places()
        assertEquals(3, places.size)
        for (sent in listOf(true, false)) {
            for (contact in listOf(Contact.UpToDate, Samples.outOfDate)) {
                state = answered.copy(sent = sent, contact = contact)
                assertEquals("sent $sent, $contact", places, places())
            }
        }
    }

    @Test
    fun everyMealShowsItsOwnGramsAndIsLoggedByItself() {
        for (food in ready().shown!!.meals.flatMap { it.planned!!.foods }) {
            compose
                .onAllNodes(hasText(text(R.string.grams_of, food.grams, food.name)))
                .assertCountEquals(1)
        }
        val lunch = text(R.string.label_and_value, text(R.string.lunch), text(R.string.mark_given))
        compose.onNodeWithContentDescription(lunch).performScrollTo().performClick()
        assertEquals(listOf("given b"), calls)
    }

    @Test
    fun withoutAPlanNoGramsAreShownAndTheReasonIs() {
        assertGramsShown(6)
        state = ready(puppy.copy(weights = emptyList()))
        assertShown(text(R.string.stopped_no_weight))
        assertGramsShown(0)
        assertShown(text(R.string.not_given_yet), 3)
        assertShown(text(R.string.why_this_much), 0)
        state = ready(puppy.copy(foods = emptyList(), settings = puppy.settings.take(2)))
        assertShown(text(R.string.stopped_no_food))
        assertShown(text(R.string.stopped_no_meals))
    }

    @Test
    fun whatIsMissingFromThePhoneIsNotCalledMissing() {
        val bare = ready(puppy.copy(foods = emptyList(), weights = emptyList(), settings = emptyList()))
        state = bare.copy(contact = Samples.outOfDate)
        assertShown(text(R.string.dog_not_here))
        for (advice in listOf(R.string.stopped_no_food, R.string.stopped_no_meals, R.string.settings_missing)) {
            assertShown(text(advice), 0)
        }
    }

    private val later = puppy.dog.createdAt.plusSeconds(86_400)
    private val waiting = puppy.copy(weights = puppy.weights + Weight("low", 3_200, later, later))

    @Test
    fun aWeightIsAnsweredWhereItIsAskedAboutWhileTheOldGramsStillShow() {
        assertShown(text(R.string.weight_needs_answer), 0)
        state = ready(waiting)
        assertShown(text(R.string.question_lower, text(R.string.kilos, "3.2"), text(R.string.kilos, "3.47")))
        assertShown(text(R.string.no_amounts_before_answer), 0)
        assertGramsShown(6)
        tap(R.string.yes_use_it)
        tap(R.string.no_it_is_wrong)
        compose.onNodeWithText(text(R.string.open_dog, puppy.dog.name)).performScrollTo().performClick()
        assertEquals(listOf("low true", "low false", "dogs ${puppy.dog.id}"), calls)
    }

    @Test
    fun aFirstWeightThatLooksWrongSaysThatThereIsNoFoodBeforeTheAnswer() {
        state = ready(puppy.copy(weights = listOf(puppy.weights.single().copy(grams = 34_700))))
        assertShown(text(R.string.question_first, text(R.string.kilos, "34.7")))
        assertShown(text(R.string.no_amounts_before_answer))
        assertShown(text(R.string.why_this_much), 0)
        assertGramsShown(0)
    }

    @Test
    fun aWeightIsAskedAboutAlsoWhenThereIsNoFoodYet() {
        state = ready(waiting.copy(settings = waiting.settings.filterNot { it.value is FoodMix }))
        assertShown(text(R.string.stopped_no_food))
        assertShown(text(R.string.yes_use_it))
        assertShown(text(R.string.no_amounts_before_answer), 0)
    }

    private fun top(
        @StringRes title: Int,
    ) = compose
        .onNodeWithText(text(title))
        .fetchSemanticsNode()
        .positionInRoot.y

    @Test
    fun questionsStandBeforeNews() {
        val less = Setting("less", Amount.Calculated(-10), later, later, updatedBy = "bo")
        val poor = PoorAppetite(3, 3, 10, Amount.Calculated(0), Amount.Calculated(-10))
        state =
            ready(waiting).shown!!.with {
                it.copy(
                    changes = listOf(PlanChange.BySetting(less, null, null)),
                    appetite = poor,
                    asksAboutAdultWeight = true,
                )
            }
        val questions = listOf(R.string.weight_needs_answer, R.string.adult_weight_question, R.string.eats_less)
        val places = (questions + R.string.food_changed).map { top(it) }
        assertEquals(places.sorted(), places)
        showNo(waiting)
        state = state.shown!!.with { it.copy(appetite = poor, asksAboutAdultWeight = true) }
        val withNo =
            listOf(
                R.string.adult_weight_question,
                R.string.eats_less,
                R.string.a_weight_not_used,
            ).map { top(it) }
        assertEquals(withNo.sorted(), withNo)
    }

    @Test
    fun dataThisVersionCannotReadGivesNoGrams() {
        state = ready(puppy.copy(hasUnreadable = true)).copy(incomplete = true)
        assertGramsShown(0)
    }

    @Test
    fun aLoggedMealSaysWhoGaveItAndHowMuch() {
        state = ready(meals = listOf(logged("bo")))
        assertShown(text(R.string.grams_of, 60, "Dry test"))
        assertLoggedBy("Bo")
        assertShown(text(R.string.undo), 0)
        tap(R.string.fed_too)
        assertEquals(listOf("open $today c null"), calls)
        calls.clear()
        state = ready(meals = listOf(logged("ann")))
        assertShown(text(R.string.fed_too), 0)
        assertLoggedBy(text(R.string.you))
        compose.onNodeWithText(text(R.string.undo)).performScrollTo().performClick()
        assertEquals(listOf("undo c ann"), calls)
    }

    private fun tap(
        @StringRes text: Int,
        index: Int = 0,
    ) = compose.onAllNodesWithText(text(text))[index].performScrollTo().performClick()

    private fun ShownDay.with(change: (ShownDay) -> ShownDay) = ready().copy(shown = change(this))

    @Test
    fun aMealLoggedByTwoAsksWhetherItWasTheSameMeal() {
        state = ready(meals = listOf(logged("ann", "bo")))
        assertShown(text(R.string.logged_by_several))
        assertShown(text(R.string.grams_of, 60, "Dry test"))
        assertShown(text(R.string.grams_of, 61, "Dry test"))
        tap(R.string.same_meal)
        tap(R.string.fed_twice)
        assertEquals(listOf("answer SAME", "answer TWICE"), calls)
    }

    @Test
    fun eachLogOfAMealLoggedTwiceHasItsOwnButtons() {
        state = ready(meals = listOf(logged("ann", "bo")))
        compose.onAllNodesWithText(text(R.string.how_much_eaten)).assertCountEquals(2)
        compose.onAllNodesWithText(text(R.string.undo)).assertCountEquals(1)
        tap(R.string.undo)
        tap(R.string.change, 0)
        tap(R.string.change, 1)
        assertEquals(listOf("undo c ann", "open $today c ann", "open $today c bo"), calls)
    }

    @Test
    fun otherChoicesOpenTheFormOfThatMeal() {
        tap(R.string.more_choices, 1)
        assertEquals(listOf("open $today b null"), calls)
    }

    @Test
    fun anAnswerIsShownAndCanBeChanged() {
        val meal = logged("ann", "bo")
        val question = meal.status as MealStatus.LoggedBySeveral
        val at = Instant.parse("2026-12-28T17:00:00Z")
        val same = meal.copy(resolution = question.answered(Resolution.Answer.SAME, "bo", at))
        state = ready(meals = listOf(same))
        assertShown(text(R.string.logged_by_several), 0)
        assertShown(text(R.string.grams_of, 60, "Dry test"))
        assertShown(text(R.string.grams_of, 61, "Dry test"))
        assertLoggedBy("Bo")
        tap(R.string.change_answer)
        state = ready(meals = listOf(meal.copy(resolution = question.answered(Resolution.Answer.TWICE, "bo", at))))
        assertShown(text(R.string.was_fed_twice))
        assertShown(text(R.string.grams_of, 61, "Dry test"))
        assertEquals(listOf("answer null"), calls)
    }

    @Test
    fun aNoteOnTheLogThatIsNotCountedCanStillBeSeen() {
        val meal =
            logged("ann", "bo").run {
                copy(
                    entries =
                        entries.map {
                            it.copy(
                                eatenPercent =
                                    50.takeIf { _ ->
                                        it.by ==
                                            "bo"
                                    },
                            )
                        },
                )
            }
        val question = meal.status as MealStatus.LoggedBySeveral
        val at = Instant.parse("2026-12-28T17:00:00Z")
        state = ready(meals = listOf(meal.copy(resolution = question.answered(Resolution.Answer.SAME, "bo", at))))
        assertShown(text(R.string.eaten_percent, 50))
    }

    @Test
    fun aDoubleLogFromEarlierDaysIsAskedAboutOpenlyWithItsDate() {
        fun both(daysAgo: Long): ShownMeal {
            val meal = logged("ann", "bo").copy(key = MealKey(today.minusDays(daysAgo), "c"))
            return puppy.mealsOn(meal.key.date, listOf(meal)).single { it.meal.key == meal.key }
        }
        state = ready().shown!!.with { it.copy(unanswered = listOf(both(1), both(3)), yesterday = listOf(both(1))) }
        assertShown(text(R.string.logged_by_several), 2)
        compose.onAllNodesWithText(text(R.string.yesterday)).assertCountEquals(1)
        assertShown(day(today.minusDays(3)))
        assertShown(text(R.string.show_earlier), 0)
        tap(R.string.same_meal, 1)
        assertEquals(listOf("answer SAME"), calls)
    }

    @Test
    fun anAnswerFromAnEarlierDayCanStillBeChanged() {
        val both = logged("ann", "bo").copy(key = MealKey(today.minusDays(3), "c"))
        val question = both.status as MealStatus.LoggedBySeveral
        val at = Instant.parse("2026-12-26T17:00:00Z")
        val meal = both.copy(resolution = question.answered(Resolution.Answer.SAME, "bo", at))
        val shown = puppy.mealsOn(meal.key.date, listOf(meal)).single { it.meal.key == meal.key }
        state = ready().shown!!.with { it.copy(answered = listOf(shown)) }
        assertShown(text(R.string.change_answer), 0)
        tap(R.string.show_earlier)
        assertShown(day(meal.key.date))
        tap(R.string.change_answer)
        assertEquals(listOf("answer null"), calls)
    }

    @Test
    fun aQuestionAboutAnotherDayIsNotShown() {
        val meal = puppy.mealsOn(today, emptyList()).last()
        val yesterday = puppy.mealsOn(today.minusDays(1), emptyList()).last()
        question = DayQuestion("dog", meal, yesterday, Instant.parse("2026-12-28T00:30:00Z"))
        assertShown(text(R.string.which_day))
        question = question?.copy(today = yesterday)
        assertShown(text(R.string.which_day), 0)
    }

    @Test
    fun howMuchWasEatenIsOneExtraStep() {
        state = ready(meals = listOf(logged("bo")))
        tap(R.string.how_much_eaten)
        compose.onNodeWithText(text(R.string.ate_half).replaceFirstChar { it.uppercase() }).performClick()
        assertEquals(listOf("eaten bo 50"), calls)
        val meal = logged("bo")
        state = ready(meals = listOf(meal.copy(entries = meal.entries.map { it.copy(eatenPercent = 50) })))
        assertShown(text(R.string.eaten_percent, 50))
    }

    @Test
    fun anUndoneLogLeavesTheMealUnloggedAndCanBeRestored() {
        val meal = logged("bo")
        state = ready(meals = listOf(meal.copy(entries = meal.entries.map { it.copy(deleted = true) })))
        assertShown(text(R.string.not_given_yet), 3)
        compose.onNodeWithText(text(R.string.restore), substring = true).performScrollTo().performClick()
        assertEquals(listOf("restore c bo"), calls)
    }

    @Test
    fun yesterdaysMissingMealsStandFirstAtNightAndAreFoundLaterInTheDay() {
        val missing = puppy.mealsOn(today.minusDays(1), emptyList())
        state = ready().shown!!.with { it.copy(yesterday = missing, isNight = true) }
        assertShown(text(R.string.yesterday_not_logged))
        assertShown(text(R.string.not_given_yet), 3)
        assertShown(text(R.string.not_logged), 3)
        state = ready().shown!!.with { it.copy(yesterday = missing, isNight = false) }
        assertShown(text(R.string.not_logged), 0)
        tap(R.string.show_earlier)
        assertShown(text(R.string.not_given_yet), 3)
        assertShown(text(R.string.not_logged), 3)
        compose.onAllNodesWithText(text(R.string.log_meal))[2].performScrollTo().performClick()
        assertEquals(listOf("open 2026-12-27 c null"), calls)
    }

    @Test
    fun aChangedAmountShowsOldAndNewAndCanBeUndone() {
        val now = puppy.dog.createdAt.plusSeconds(86_400)
        val less =
            puppy.copy(
                settings =
                    puppy.settings + Setting("less", Amount.Calculated(-10), now, now, updatedBy = "bo"),
            )
        val change = less.recentChanges(today, now.plusSeconds(60)).first { it.id.startsWith("less") }
        val before = puppy.served((puppy.plan(today) as DayPlan.Calculated).foods)
        state = ready(less).run { copy(shown = shown!!.copy(changes = listOf(change), foodsBefore = before)) }
        assertShown(madeByBo(now))
        val foods = before.joinToString { text(R.string.grams_of, it.grams, it.name) }
        assertShown(text(R.string.per_day_without_change, foods))
        assertShown(text(R.string.food_before_all, foods, "").substringBefore(foods) + foods)
        tap(R.string.undo)
        tap(R.string.close)
        assertEquals(listOf("undo change", "close change"), calls)
    }

    @Test
    fun anAmountSavedTwiceShowsTheFirstPersonAndNoUndo() {
        val amount = Amount.Calculated(-10)
        val first = Setting("first", amount, justNow.minusSeconds(60), justNow.minusSeconds(60), updatedBy = "bo")
        val record = puppy.copy(settings = puppy.settings + first + Setting("again", amount, justNow, justNow))
        val change = record.recentChanges(today, justNow).single { it.id.startsWith("first") }
        state = ready(record).run { copy(shown = shown!!.copy(changes = listOf(change))) }
        assertShown(madeByBo(justNow.minusSeconds(60)))
        assertShown(text(R.string.per_day_before_change, foods(puppy)))
        assertShown(text(R.string.per_day_before, foods(record)))
        assertShown(text(R.string.undo), 0)
    }

    @Test
    fun aSettingIsToldAboutWithoutOldFoodWhenNobodyKnowsIt() {
        val setting = Setting("range", AdultWeight(8_000, 9_000), justNow, justNow, updatedBy = "bo")
        state = ready().run { copy(shown = shown!!.copy(changes = listOf(PlanChange.SettingChanged(setting)))) }
        assertShown(text(R.string.a_setting_changed))
        assertShown(text(R.string.food_before_unknown))
        assertShown(text(R.string.check_amounts))
        assertShown(madeByBo())
        assertShown(text(R.string.food_changed), 0)
        assertShown(text(R.string.undo), 0)
        val stopped = ready(puppy.copy(weights = emptyList()))
        state = stopped.copy(shown = stopped.shown!!.copy(changes = listOf(PlanChange.SettingChanged(setting))))
        assertShown(text(R.string.food_before_unknown))
        assertShown(text(R.string.check_amounts), 0)
        val unsure = PlanChange.BySetting(setting, null, null, isFoodChanged = false)
        state = ready().run { copy(shown = shown!!.copy(changes = listOf(unsure))) }
        assertShown(text(R.string.a_setting_changed))
        assertShown(text(R.string.food_changed), 0)
    }

    @Test
    fun aChangeThatCameLateSaysWhenItWasMadeAndWhenItCame() {
        fun shown(
            at: Instant,
            came: Instant?,
            by: String? = "bo",
        ) {
            val setting = Setting("less", Amount.Calculated(-10), at, at, updatedBy = by)
            val change = PlanChange.BySetting(setting, null, null)
            val late = CameLate(came?.let { mapOf(change.id to it) }.orEmpty())
            state = ready(puppy.copy(cameLate = late)).run { copy(shown = shown!!.copy(changes = listOf(change))) }
        }
        val before = justNow.minusSeconds(60 * 3_600)
        val late = text(R.string.came_late, day(today.minusDays(3)), day(today))
        shown(before, justNow)
        assertShown(late)
        assertShown(madeByBo(before))
        shown(before, justNow, by = null)
        assertShown(late)
        assertShown(text(R.string.changed_on, day(today.minusDays(3)), "").trim())
        shown(justNow.minusSeconds(60), justNow)
        assertShown(text(R.string.came_late, "", "").substringBefore(" ,").trim(), 0)
        assertShown(madeByBo(justNow.minusSeconds(60)))
    }

    private val justNow = today.atTime(9, 0).toInstant(ZoneOffset.UTC)
    private val weighed = puppy.copy(weights = puppy.weights + Weight("new", 3_900, justNow, justNow.minusSeconds(9)))

    private fun showChange(weight: Weight): DogRecord {
        val record = weighed.with(checkNotNull(weighed.changeWeight(weight)).stored("bo", justNow))
        val changes = record.recentChanges(today, justNow).filter { it.at == justNow }
        state = ready(record).run { copy(shown = shown!!.copy(changes = changes)) }
        return record
    }

    private fun foods(record: DogRecord) =
        record
            .served((record.plan(today) as DayPlan.Calculated).foods)
            .joinToString { text(R.string.grams_of, it.grams, it.name) }

    @Test
    fun aRefusedWeightShowsOldAndNewWhoDidItAndUndo() {
        val after = showChange(weighed.weights.last().decided(false))
        assertShown(text(R.string.food_changed))
        assertShown(text(R.string.weight_marked_wrong, text(R.string.kilos, "3.9")))
        assertShown(text(R.string.per_day_with_weight_before, text(R.string.kilos, "3.9"), foods(weighed)))
        assertShown(text(R.string.per_day_before, foods(after)))
        assertShown(madeByBo())
        tap(R.string.undo)
        assertEquals(listOf("undo change"), calls)
    }

    private fun showNo(
        before: DogRecord,
        now: DogRecord.() -> DogRecord = { this },
    ) {
        val question = checkNotNull(before.weightQuestion)
        val no = before.with(checkNotNull(before.answer(question, use = false, before)).stored("bo", justNow)).now()
        val changes = no.recentChanges(today, justNow).filterIsInstance<PlanChange.WeightNotUsed>()
        assertEquals(1, changes.size)
        state = ready(no).run { copy(shown = shown!!.copy(changes = changes)) }
    }

    @Test
    fun aNoToALowerWeightSaysWhatIsUsedAndKeepsTheAdvice() {
        showNo(waiting)
        assertShown(text(R.string.a_weight_not_used))
        assertShown(text(R.string.weight_not_used, text(R.string.kilos, "3.2"), text(R.string.kilos, "3.47")))
        assertShown(text(R.string.weigh_again))
        assertShown(madeByBo())
        assertShown(text(R.string.weight_needs_answer), 0)
        assertShown(text(R.string.food_changed), 0)
        assertGramsShown(6)
        tap(R.string.undo)
        tap(R.string.close)
        assertEquals(listOf("undo change", "close change"), calls)
    }

    @Test
    fun aNoToAnotherWeightThanALowerOneGivesNoAdviceAboutWeightLoss() {
        showNo(puppy.copy(weights = puppy.weights + Weight("gain", 6_500, later, later)))
        assertShown(text(R.string.weight_not_used, text(R.string.kilos, "6.5"), text(R.string.kilos, "3.47")))
        assertShown(text(R.string.weigh_again), 0)
        showNo(puppy.copy(weights = listOf(puppy.weights.single().copy(grams = 34_700))))
        assertShown(text(R.string.weight_not_used_none, text(R.string.kilos, "34.7")))
        assertShown(text(R.string.stopped_no_weight))
        assertShown(text(R.string.weigh_again), 0)
    }

    @Test
    fun aNoThatCannotOnlyBeAskedAgainLeadsToTheDog() {
        val late = Weight("late", 3_600, later.minusSeconds(60), justNow, usedBefore = emptyList())
        showNo(waiting) { copy(weights = weights + late) }
        assertShown(text(R.string.weight_not_used, text(R.string.kilos, "3.2"), text(R.string.kilos, "3.6")))
        assertShown(text(R.string.weigh_again))
        assertShown(text(R.string.undo), 0)
        tap(R.string.close)
        compose.onNodeWithText(text(R.string.open_dog, puppy.dog.name)).performScrollTo().performClick()
        assertEquals(listOf("close change", "dogs ${puppy.dog.id}"), calls)
    }

    @Test
    fun aLowerWeightThatWasUsedKeepsTheAdviceWhenItIsRefused() {
        val approved =
            waiting.with(
                checkNotNull(waiting.changeWeight(waiting.weights.last().decided(true)))
                    .stored("ann", justNow.minusSeconds(60)),
            )
        val no =
            approved.with(
                checkNotNull(approved.changeWeight(approved.weights.last().decided(false))).stored("bo", justNow),
            )
        val changes = no.recentChanges(today, justNow)
        state = ready(no).run { copy(shown = shown!!.copy(changes = changes)) }
        assertShown(text(R.string.food_changed))
        assertShown(text(R.string.weigh_again))
        assertShown(text(R.string.a_weight_not_used), 0)
    }

    @Test
    fun aCorrectedWeightShowsOldAndNewWithoutUndo() {
        val after = showChange(weighed.weights.last().copy(grams = 3_400))
        assertShown(text(R.string.weight_changed, text(R.string.kilos, "3.4")))
        assertShown(text(R.string.per_day_with_weight_before, text(R.string.kilos, "3.9"), foods(weighed)))
        assertShown(text(R.string.per_day_before, foods(after)))
        assertShown(text(R.string.undo), 0)
    }

    @Test
    fun aWeightWithoutANoteIsToldAboutWithoutSayingThatTheFoodChanged() {
        val unknown = weighed.weights.last().copy(changedAt = justNow, changedBy = "bo")
        val changes = listOf(PlanChange.WeightChanged(unknown))
        state = ready(weighed).run { copy(shown = shown!!.copy(changes = changes)) }
        assertShown(text(R.string.a_weight_changed))
        assertShown(text(R.string.used_before_unknown))
        assertShown(madeByBo())
        assertShown(text(R.string.food_changed), 0)
        assertShown(text(R.string.undo), 0)
    }

    @Test
    fun lessFoodIsOnlySuggestedBesideTheWeightAndTheAdvice() {
        val poor = PoorAppetite(3, 3, 10, Amount.Calculated(0), Amount.Calculated(-10))
        state = ready().shown!!.with { it.copy(appetite = poor) }
        assertShown(text(R.string.eats_less_ill))
        assertShown(text(R.string.kilos, "3.47"))
        assertShown("447\u00A0kcal")
        tap(R.string.use_proposal)
        tap(R.string.keep_amount)
        assertEquals(listOf("amount true", "amount false"), calls)
        val none = poor.copy(proposed = null, reasons = setOf(NoLessFood.BELOW_TARGET, NoLessFood.NEW_WEIGHT_NEEDED))
        state = ready().shown!!.with { it.copy(appetite = none) }
        assertShown(text(R.string.no_less_below_target))
        assertShown(text(R.string.no_less_new_weight))
        assertShown(text(R.string.no_less_too_much_left), 0)
        assertShown(text(R.string.eats_less_no_proposal))
        assertShown(text(R.string.use_proposal), 0)
        state = ready().shown!!.with { it.copy(appetite = poor) }.copy(contact = Samples.outOfDate)
        assertShown(text(R.string.eats_less), 0)
    }

    private fun changing(startsOn: LocalDate) =
        puppy.run {
            val at = today.atTime(5, 0).toInstant(ZoneOffset.UTC)
            val change = FoodChange.Running("wet", startsOn, 5)
            val mix = FoodMix(listOf(FoodPart("dry", 70, change), FoodPart("wet", 30)))
            copy(settings = settings + Setting("change", mix, at, at, updatedBy = "bo"))
        }

    @Test
    fun aFoodChangeStandsUnderTheMealsWithItsDay() {
        assertShown(text(R.string.food_change_from_to, "Dry test", "Wet test"), 0)
        state = ready(changing(today.minusDays(1)))
        assertShown(text(R.string.change_day, 2, 5))
        val change = compose.onNodeWithText(text(R.string.change_day, 2, 5)).performScrollTo()
        val lastMeal = compose.onNodeWithText(text(R.string.dinner), substring = true)
        val under = change.fetchSemanticsNode().positionInRoot.y
        assertTrue(under > lastMeal.fetchSemanticsNode().positionInRoot.y)
    }

    @Test
    fun aFoodChangeThatBeginsLaterIsToldAboutOnceWithUndo() {
        val record = changing(today.plusDays(2))
        val at = today.atTime(6, 0).toInstant(ZoneOffset.UTC)
        state = ready(record).shown!!.with { it.copy(changes = record.recentChanges(today, at)) }
        assertShown(text(R.string.coming_food_changed))
        assertShown(text(R.string.food_today_same))
        tap(R.string.undo)
        assertEquals(listOf("undo change"), calls)
    }

    @Test
    fun leftoversAfterAFoodChangeKeepTheAdviceAndSayWhyThereIsNoSuggestion() {
        val reasons = setOf(NoLessFood.FOOD_CHANGED_LATELY)
        val poor = PoorAppetite(3, 3, 10, Amount.Calculated(0), proposed = null, reasons = reasons)
        state = ready().shown!!.with { it.copy(appetite = poor) }
        assertShown(text(R.string.eats_less_ill))
        assertShown(text(R.string.no_less_food_changed))
        assertShown(text(R.string.use_proposal), 0)
    }

    @Test
    fun aDogThatHasTurnedOneIsAskedAbout() {
        assertShown(text(R.string.see_adult), 0)
        state = ready(puppy.copy(dog = puppy.dog.copy(birthDate = today.minusYears(1))))
        tap(R.string.see_adult)
        assertEquals(listOf("adult"), calls)
    }

    @Test
    fun theReasonsForTheAmountCanBeRead() {
        compose.onNodeWithText(text(R.string.why_this_much)).performScrollTo().performClick()
        assertShown(text(R.string.why_source))
        assertShown(text(R.string.why_meal, text(R.string.lunch), 35))
    }

    private fun dayAt(
        hour: Int,
        vararg meals: Meal,
    ) = Samples.ready(puppy, today, meals.toList()) { at(today.atTime(hour, 40).toInstant(ZoneOffset.UTC)) }

    private fun assertNext(
        @StringRes meal: Int?,
    ) {
        val next = compose.onAllNodesWithText(" · " + text(R.string.next_meal), substring = true)
        next.assertCountEquals(if (meal == null) 0 else 1)
        if (meal != null) next[0].assert(hasText(text(meal), substring = true))
    }

    @Test
    fun theNextMealStandsOutAndTheOnesThatPassedAreCalledNotLogged() {
        state = dayAt(hour = 6)
        assertNext(R.string.breakfast)
        assertShown(text(R.string.not_logged), 0)
        state = dayAt(hour = 23)
        assertNext(checkNotNull(state.nextName()))
        assertShown(text(R.string.not_given_yet), checkNotNull(state.shown).notYet.size)
        assertShown(text(R.string.not_logged), 3 - checkNotNull(state.shown).notYet.size)
        val all = listOf("a", "b", "c").map { logged("bo").copy(key = MealKey(today, it)) }
        state = dayAt(hour = 23, *all.toTypedArray())
        assertNext(null)
        assertShown(text(R.string.not_logged), 0)
    }

    private fun TodayPage.nextName() =
        when (shown?.next?.slotId) {
            "a" -> R.string.breakfast
            "b" -> R.string.lunch
            "c" -> R.string.dinner
            else -> null
        }

    @Test
    fun aMealThatCannotBeReadOffersNothingAndSaysSo() {
        state = ready(meals = listOf(logged("bo").copy(hasUnreadable = true)))
        assertShown(text(R.string.unreadable))
        compose.onAllNodesWithText(text(R.string.mark_given)).assertCountEquals(2)
        assertShown(text(R.string.not_given_yet), 2)
    }

    @Test
    fun whatIsRestoredIsSaidOnTheButton() {
        for (of in MealEntry.State.entries) {
            val meal = logged("bo")
            state = ready(meals = listOf(meal.copy(entries = meal.entries.map { it.copy(state = of, deleted = true) })))
            val given = text(R.string.restore_given, "").trim()
            val skipped = text(R.string.restore_skipped, "").trim()
            assertShown(given, if (of == MealEntry.State.GIVEN) 1 else 0)
            assertShown(skipped, if (of == MealEntry.State.SKIPPED) 1 else 0)
            val shown = if (of == MealEntry.State.GIVEN) given else skipped
            compose.onNodeWithText(shown, substring = true).performScrollTo().performClick()
        }
        assertEquals(listOf("restore c bo", "restore c bo"), calls)
    }

    /** TalkBack reads one button at a time. */
    @Test
    fun theButtonsOfAMealLoggedTwiceSayWhichMealAndWhoseLog() {
        state = ready(meals = listOf(logged("ann", "bo")))
        val dinner = text(R.string.dinner)
        for (answer in listOf(R.string.same_meal, R.string.fed_twice)) {
            compose.onNodeWithContentDescription(text(R.string.label_and_value, dinner, text(answer))).assertExists()
        }
        for (button in listOf(R.string.change, R.string.how_much_eaten)) {
            val ofDinner = text(R.string.label_and_value, dinner, text(button))
            for (name in listOf(text(R.string.you), "Bo")) {
                val saysMeal = hasContentDescription(ofDinner, substring = true)
                compose.onNode(saysMeal and hasContentDescription(name, substring = true)).assertExists()
            }
        }
    }

    private fun allLogged(last: MealEntry.State = MealEntry.State.GIVEN) =
        listOf("a", "b", "c").map { slot ->
            val entry = Samples.given("bo", 60, fedAt).copy(state = if (slot == "c") last else MealEntry.State.GIVEN)
            Meal(MealKey(today, slot), listOf(entry))
        }

    private fun assertDogs(
        why: String,
        count: Int,
    ) = assertEquals(why, count, compose.onAllNodesWithTag(LOGRES_DOG).fetchSemanticsNodes().size)

    @Test
    fun logresDogIsThereOnlyWhenEveryMealIsGivenAndNothingIsWrong() {
        val happy = ready(meals = allLogged())
        state = happy
        assertDogs("every meal is given", 1)
        for ((why, sad) in mapOf(
            "one is missing" to ready(meals = allLogged().take(2)),
            "one was skipped" to ready(meals = allLogged(MealEntry.State.SKIPPED)),
            "one is logged by two" to ready(meals = allLogged().take(2) + logged("ann", "bo")),
            "not sent" to happy.copy(sent = false),
            "not checked" to happy.copy(contact = Samples.outOfDate),
            "something can't be read" to happy.copy(incomplete = true),
            "a message" to
                happy.copy(
                    shown =
                        happy.shown?.copy(
                            appetite = PoorAppetite(3, 3, 10, Amount.Calculated(0), Amount.Calculated(-10)),
                        ),
                ),
        )) {
            state = sad
            assertDogs(why, 0)
        }
        state = happy
        refused = true
        assertDogs("refused", 0)
    }

    @Test
    fun withoutADogTheAppAsksForOneOnlyWhenItKnows() {
        val none = ready().copy(dogs = emptyList(), shown = null)
        state = none.copy(contact = Samples.outOfDate)
        assertShown(text(R.string.no_dogs_here))
        assertDogs("not checked", 0)
        state = none
        assertShown(text(R.string.no_dog_yet))
        assertDogs("no dog yet", 1)
        for (warning in listOf(none.copy(sent = false), none.copy(incomplete = true))) {
            state = warning
            assertDogs("a warning", 0)
        }
        tap(R.string.add_dog)
        assertEquals(listOf("dogs null"), calls)
    }

    @Test
    fun oneOfTwoUndoneLogsIsChosenByWhoAndWhen() {
        val both = logged("ann", "bo")
        state = ready(meals = listOf(both.copy(entries = both.entries.map { it.copy(deleted = true) })))
        tap(R.string.restore)
        compose.onNode(hasText(" Bo", substring = true) and hasClickAction()).performClick()
        assertEquals(listOf("restore c bo"), calls)
    }

    @Test
    fun aLogUndoneByOneOfTwoCanBeRestored() {
        val both = logged("ann", "bo")
        state = ready(meals = listOf(both.copy(entries = both.entries.map { it.copy(deleted = it.by == "bo") })))
        tap(R.string.change)
        compose.onNode(hasText(text(R.string.restore), substring = true) and hasClickAction()).performClick()
        tap(R.string.change)
        compose.onNodeWithText(text(R.string.change_log)).performClick()
        assertEquals(listOf("restore c bo", "open $today c ann"), calls)
    }
}
