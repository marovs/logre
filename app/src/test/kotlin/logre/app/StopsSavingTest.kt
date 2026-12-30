package logre.app

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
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
import logre.app.data.Session
import logre.app.dog.BodyForm
import logre.app.dog.BodyFormScreen
import logre.app.dog.CorrectWeight
import logre.app.dog.WeightForm
import logre.app.food.AmountForm
import logre.app.food.ChangeDaysForm
import logre.app.food.FoodFields
import logre.app.food.FoodForm
import logre.app.food.MealsForm
import logre.app.food.SharesForm
import logre.app.food.StartChangeForm
import logre.app.food.StopChangeForm
import logre.app.food.TreatShareForm
import logre.app.today.AdultForm
import logre.app.today.AdultFormScreen
import logre.app.today.MealFields
import logre.app.today.MealForm
import logre.app.ui.LogreTheme
import logre.app.ui.Now
import logre.domain.dog.Activity
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.LifeStage
import logre.domain.dog.MealSlots
import logre.domain.dog.Setting
import logre.domain.dog.SettingValue
import logre.domain.food.Food
import logre.domain.food.savedMealSlots
import logre.domain.meal.Meal
import logre.domain.meal.MealKey
import logre.domain.meal.mealToLog
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** *Save* is always in sight, so what stops it must come into sight too, on a small phone and without scrolling. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h400dp")
class StopsSavingTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 28)
    private val noon = Instant.parse("2026-12-28T12:00:00Z")
    private val session = Session("ann", "home", ZoneOffset.UTC)
    private val ada = Samples.puppy(today, ZoneOffset.UTC, "Ada")
    private var saves = 0

    private fun text(
        @StringRes id: Int,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun show(form: @Composable () -> Unit) = compose.setContent { LogreTheme { form() } }

    private fun field(
        @StringRes label: Int,
    ) = compose.onNode(hasSetTextAction() and hasText(text(label))).performScrollTo()

    private fun tapSave() = compose.onNodeWithText(text(R.string.save)).performClick()

    private fun assertSeen(
        @StringRes said: Int,
    ) = compose.onNode(hasText(text(said).substringBefore("%"), substring = true)).assertIsDisplayed()

    private fun assertNotSeen(
        @StringRes said: Int,
    ) = compose.onNode(hasText(text(said).substringBefore("%"), substring = true)).assertIsNotDisplayed()

    private fun changedByBo(value: SettingValue) =
        ada.copy(settings = ada.settings + Setting("bo", value, noon, noon, updatedBy = "bo"))

    private fun ada(change: (Food) -> Food) = ada.copy(foods = ada.foods.map(change))

    /** What stopped it is at the top, so [last] in the form is scrolled to first. */
    private fun assertStops(
        last: SemanticsMatcher,
        vararg said: Int,
    ) {
        compose.onNode(last).performScrollTo()
        tapSave()
        compose.onNodeWithText(text(R.string.save_anyway)).assertIsDisplayed()
        assertSeen(R.string.changed_meanwhile)
        for (text in said) assertSeen(text)
    }

    private fun foodForm(kind: FoodForm.Kind) = FoodForm(kind, session, ada, today)

    @Test
    fun mealsThatDoNotMakeAWholeDay() {
        show { MealsForm(foodForm(FoodForm.Kind.MEALS), Now(ada, today), { saves++ }, {}, {}) }
        compose.onNode(hasSetTextAction() and hasText("40")).performScrollTo().performTextReplacement("30")
        tapSave()
        assertSeen(R.string.sum_problem)
        assertEquals(0, saves)
    }

    @Test
    fun sharesThatDoNotMakeAWhole() {
        show { SharesForm(foodForm(FoodForm.Kind.SHARES), Now(ada, today), { saves++ }, {}, {}) }
        compose.onNode(hasSetTextAction() and hasText("70")).performScrollTo().performTextReplacement("60")
        tapSave()
        assertSeen(R.string.sum_problem)
        assertEquals(0, saves)
    }

    private val changing =
        changedByBo(FoodMix(listOf(FoodPart("dry", 70, FoodChange.Running("wet", today, 5)), FoodPart("wet", 30))))

    @Test
    fun aFoodChangeWithoutANumberOfDays() {
        show { StartChangeForm(foodForm(FoodForm.Kind.START_CHANGE), Now(ada, today), { saves++ }, {}, {}) }
        compose.onAllNodesWithText("Dry test")[0].performScrollTo().performClick()
        compose.onAllNodesWithText("Wet test")[1].performScrollTo().performClick()
        tapSave()
        assertSeen(R.string.number_of_days_problem)
        assertEquals(0, saves)
        field(R.string.number_of_days).performTextReplacement("7")
        compose.onNodeWithText(text(R.string.day_by_day)).assertExists()
        tapSave()
        assertEquals(1, saves)
    }

    @Test
    fun aFoodChangeWhileAnotherIsOnItsWay() {
        show { StartChangeForm(foodForm(FoodForm.Kind.START_CHANGE), Now(changing, today), { saves++ }, {}, {}) }
        field(R.string.number_of_days).performTextReplacement("7")
        tapSave()
        assertSeen(R.string.already_changing)
        assertEquals(0, saves)
    }

    @Test
    fun aFoodChangeWithoutGramsToShow() {
        val unknown = ada.copy(weights = emptyList())
        show { StartChangeForm(foodForm(FoodForm.Kind.START_CHANGE), Now(unknown, today), { saves++ }, {}, {}) }
        compose.onAllNodesWithText("Dry test")[0].performScrollTo().performClick()
        compose.onAllNodesWithText("Wet test")[1].performScrollTo().performClick()
        field(R.string.number_of_days).performTextReplacement("7")
        tapSave()
        assertSeen(R.string.change_no_amounts)
        assertEquals(0, saves)
    }

    @Test
    fun anotherNumberOfDaysThatIsTooHigh() {
        val form = FoodForm(FoodForm.Kind.CHANGE_DAYS, session, changing, today)
        show { ChangeDaysForm(form, Now(changing, today), { saves++ }, {}, {}) }
        field(R.string.days_left).performTextReplacement("31")
        tapSave()
        assertSeen(R.string.number_of_days_problem)
        assertEquals(0, saves)
    }

    @Test
    fun aStopWithoutAChoice() {
        val form = FoodForm(FoodForm.Kind.STOP_CHANGE, session, changing, today)
        show { StopChangeForm(form, Now(changing, today), { saves++ }, {}, {}) }
        tapSave()
        assertSeen(R.string.stop_problem)
        assertEquals(0, saves)
    }

    /** What is gone can't be chosen, and the form says why. */
    @Test
    fun aStopNeverOffersAFoodThatIsDeleted() {
        val now = changing.copy(foods = changing.foods.map { if (it.id == "dry") it.copy(deleted = true) else it })
        val form = FoodForm(FoodForm.Kind.STOP_CHANGE, session, now, today)
        show { StopChangeForm(form, Now(now, today), { saves++ }, {}, {}) }
        compose.onNodeWithText("Dry test", substring = true).assertExists()
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.onNodeWithText(context.getString(R.string.stop_at_old, "Dry test")).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.stop_at_new, "Wet test")).performScrollTo().performClick()
        tapSave()
        assertEquals(1, saves)
    }

    @Test
    fun aStopOfAFoodChangeThatSomebodyElseHasPaused() {
        val paused = FoodMix(listOf(FoodPart("dry", 70, FoodChange.Paused("wet", 20)), FoodPart("wet", 30)))
        val now =
            changing.copy(
                settings =
                    changing.settings + Setting("bo2", paused, noon, noon.plusSeconds(1), updatedBy = "bo"),
            )
        var form by mutableStateOf(FoodForm(FoodForm.Kind.STOP_CHANGE, session, changing, today))
        show { StopChangeForm(form, Now(now, today), { form = form.copy(seen = now) }, {}, {}) }
        val context = ApplicationProvider.getApplicationContext<Context>()
        val new = hasText(context.getString(R.string.stop_at_new, "Wet test"))
        compose.onNode(new).performScrollTo().performClick()
        assertStops(new, R.string.save_again)
    }

    @Test
    fun sharesWhenTheFoodChangeIsOverMeanwhile() {
        val last = today.plusDays(4)
        var form by mutableStateOf(FoodForm(FoodForm.Kind.SHARES, session, changing, today))
        show { SharesForm(form, Now(changing, last), { form = form.copy(seenOn = last) }, {}, {}) }
        compose.onNode(hasSetTextAction() and hasText("70")).performScrollTo().performTextReplacement("80")
        compose.onNode(hasSetTextAction() and hasText("30")).performScrollTo().performTextReplacement("20")
        tapSave()
        compose.onNodeWithText(text(R.string.save_anyway)).assertIsDisplayed()
        assertSeen(R.string.change_over_meanwhile)
        assertSeen(R.string.save_again)
    }

    @Test
    fun anUnusualAmount() {
        show { AmountForm(foodForm(FoodForm.Kind.AMOUNT), Now(ada, today), { saves++ }, {}, {}) }
        compose.onNodeWithText(text(R.string.amount_pinned)).performScrollTo().performClick()
        field(R.string.kcal_per_day).performTextReplacement("1500")
        tapSave()
        assertSeen(R.string.amount_unusual)
        assertSeen(R.string.amount_is_meant)
        assertEquals(0, saves)
    }

    @Test
    fun aLargeShareForTreats() {
        show { TreatShareForm(foodForm(FoodForm.Kind.TREATS), Now(ada, today), { saves++ }, {}, {}) }
        field(R.string.percent).performTextReplacement("50")
        tapSave()
        assertSeen(R.string.treat_share_large)
        assertSeen(R.string.treat_share_is_meant)
        assertEquals(0, saves)
        compose.onNodeWithText(text(R.string.treat_share_is_meant)).performScrollTo().performClick()
        tapSave()
        assertEquals(1, saves)
    }

    @Test
    fun anAmountThatSomebodyElseHasChanged() {
        var now by mutableStateOf<DogRecord>(ada)
        var form by mutableStateOf(foodForm(FoodForm.Kind.AMOUNT))
        show { AmountForm(form, Now(now, today), { form = form.copy(seen = now) }, {}, {}) }
        compose.onNodeWithText(text(R.string.amount_less)).performScrollTo().performClick()
        now = changedByBo(Amount.Calculated(-10))
        field(R.string.percent).performTextReplacement("5")
        tapSave()
        compose.onNodeWithText(text(R.string.save_anyway)).assertIsDisplayed()
        assertSeen(R.string.changed_meanwhile)
        assertSeen(R.string.save_again)
    }

    @Test
    fun sharesThatSomebodyElseHasChanged() {
        val now = changedByBo(FoodMix(listOf(FoodPart("dry", 60), FoodPart("wet", 40))))
        var form by mutableStateOf(foodForm(FoodForm.Kind.SHARES))
        show { SharesForm(form, Now(now, today), { form = form.copy(seen = now) }, {}, {}) }
        assertStops(hasSetTextAction() and hasText("30"), R.string.save_again)
    }

    /** Bo gives only the dry food now, and has deleted the wet one. */
    @Test
    fun sharesWithAFoodThatSomebodyElseHasDeleted() {
        val changed = changedByBo(FoodMix(listOf(FoodPart("dry", 100))))
        val foods =
            changed.foods.map {
                if (it.id ==
                    "wet"
                ) {
                    it.copy(deleted = true, updatedAt = noon, updatedBy = "bo")
                } else {
                    it
                }
            }
        val now = changed.copy(foods = foods)
        var form by mutableStateOf(foodForm(FoodForm.Kind.SHARES))
        show { SharesForm(form, Now(now, today), { form = form.copy(seen = now) }, {}, {}) }
        tapSave()
        assertSeen(R.string.stopped_food_deleted)
        compose.onNode(hasSetTextAction() and hasText("70")).performScrollTo()
        compose.onNodeWithText(text(R.string.save_anyway)).performClick()
        assertSeen(R.string.stopped_food_deleted)
    }

    @Test
    fun mealsThatSomebodyElseHasChanged() {
        val slots = checkNotNull(ada.savedMealSlots).slots
        val now =
            changedByBo(MealSlots(slots.zip(listOf(50, 25, 25)) { slot, percent -> slot.copy(percent = percent) }))
        var form by mutableStateOf(foodForm(FoodForm.Kind.MEALS))
        show { MealsForm(form, Now(now, today), { form = form.copy(seen = now) }, {}, {}) }
        assertStops(hasText(text(R.string.share_equally)), R.string.save_again)
    }

    @Test
    fun aFoodThatSomebodyElseHasChanged() {
        val now = ada { if (it.id == "dry") it.copy(kcalPerKg = 4_000, updatedAt = noon, updatedBy = "bo") else it }
        var form by mutableStateOf(foodForm(FoodForm.Kind.FOOD).copy(food = ada.foods.first { it.id == "dry" }))
        show { FoodFields(form, Now(now, today), { form = form.copy(seen = now) }, { _, _, _ -> }, {}, {}) }
        assertStops(hasSetTextAction() and hasText(text(R.string.bag_kilos)))
    }

    @Test
    @Config(qualifiers = "w360dp-h400dp", fontScale = 2f)
    fun aWeightThatSomebodyElseHasChanged() {
        val shown = ada.weights.first()
        val theirs = shown.copy(grams = 3_600, changedAt = noon, changedBy = "bo")
        val now = ada.copy(weights = ada.weights.map { if (it.id == shown.id) theirs else it })
        var form by mutableStateOf(WeightForm(session, today, "Ada", "Ada", shown))
        show { CorrectWeight(form, now, today, { form = form.copy(seen = theirs) }, {}, {}) }
        field(R.string.weight).performTextReplacement("3.9")
        compose.onNode(hasText(text(R.string.weighed_on), substring = true)).performScrollTo()
        assertNotSeen(R.string.changed_meanwhile)
        tapSave()
        assertSeen(R.string.changed_meanwhile)
    }

    @Test
    fun feedingAsAnAdultThatSomebodyElseHasChanged() {
        val now = changedByBo(LifeStage.Adult(7_500, Activity.LOW))
        var form by mutableStateOf(AdultForm(session, ada))
        show { AdultFormScreen(form, Samples.ready(now, today), { form = form.copy(seen = now.lifeStage) }, {}, {}) }
        val moderate = hasText(text(R.string.activity_moderate))
        compose.onNode(moderate).performScrollTo().performClick()
        assertStops(moderate, R.string.save_again)
    }

    @Test
    fun aLogThatSomebodyElseHasCorrected() {
        val entry = Samples.given("ann", 60, noon)
        val corrected = entry.copy(foods = entry.foods.map { it.copy(grams = 80) })
        val day = Samples.ready(ada, today, listOf(Meal(MealKey(today, "a"), listOf(corrected))))
        val meal = ada.mealToLog(checkNotNull(Samples.ready(ada, today).shown).meals.first(), entry, "ann", noon)
        var form by mutableStateOf(MealForm(session, "Ada", meal, seen = emptySet()))
        show { MealFields(form, day, { noon }, { form = form.copy(seenEntry = corrected) }, {}, {}, {}) }
        assertStops(hasText(text(R.string.undo_log)))
    }

    @Test
    fun aFoodWithoutEnergy() {
        show { FoodFields(foodForm(FoodForm.Kind.FOOD), Now(ada, today), { saves++ }, { _, _, _ -> }, {}, {}) }
        field(R.string.food_name).performTextReplacement("New test")
        compose.onNodeWithText(text(R.string.dry_food)).performScrollTo().performClick()
        field(R.string.bag_kilos)
        tapSave()
        compose.onNodeWithText(text(R.string.energy_problem), useUnmergedTree = true).assertIsDisplayed()
        assertEquals(0, saves)
    }

    @Test
    fun aMealThatSomebodyElseHasLogged() {
        val entry = Samples.given("bo", 60, noon)
        val day = Samples.ready(ada, today)
        val logged = Samples.ready(ada, today, listOf(Meal(MealKey(today, "a"), listOf(entry))))
        val meal = ada.mealToLog(checkNotNull(day.shown).meals.first(), entry = null, by = "ann", now = noon)
        var form by mutableStateOf(MealForm(session, "Ada", meal, seen = emptySet()))
        show { MealFields(form, logged, { noon }, { form = form.copy(seen = setOf(entry.covered)) }, {}, {}, {}) }
        compose.onNode(hasSetTextAction() and hasText("Wet test", substring = true)).performScrollTo()
        tapSave()
        compose.onNodeWithText(text(R.string.log_anyway)).assertIsDisplayed()
        assertSeen(R.string.already_logged)
    }

    @Test
    fun aBodyCheckWithoutAScore() {
        val form = BodyForm(session, "Ada", today, "id")
        show { BodyFormScreen(form, ada, today, { saves++ }, {}, {}) }
        field(R.string.note)
        tapSave()
        assertSeen(R.string.which_fits_problem)
        assertEquals(0, saves)
    }

    @Test
    fun anUnlikelyTargetWeight() {
        show { AdultFormScreen(AdultForm(session, ada), Samples.ready(ada, today), { saves++ }, {}, {}) }
        field(R.string.target_weight).performTextReplacement("80")
        compose.onNodeWithText(text(R.string.activity_moderate)).performScrollTo().performClick()
        tapSave()
        assertSeen(R.string.target_is_meant)
        assertEquals(0, saves)
    }
}
