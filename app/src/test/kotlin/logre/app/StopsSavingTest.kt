package logre.app

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.data.Session
import logre.app.food.AmountForm
import logre.app.food.FoodFields
import logre.app.food.FoodForm
import logre.app.food.MealsForm
import logre.app.food.SharesForm
import logre.app.today.AdultForm
import logre.app.today.AdultFormScreen
import logre.app.today.MealFields
import logre.app.today.MealForm
import logre.app.ui.LogreTheme
import logre.app.ui.Now
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.Setting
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

    private fun changedByBo() =
        ada.copy(
            settings =
                ada.settings + Setting("bo", Amount.Calculated(-10), noon, noon, updatedBy = "bo"),
        )

    private fun foodForm(kind: FoodForm.Kind) = FoodForm(kind, session, ada)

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
    fun anAmountThatSomebodyElseHasChanged() {
        var now by mutableStateOf<DogRecord>(ada)
        var form by mutableStateOf(foodForm(FoodForm.Kind.AMOUNT))
        show { AmountForm(form, Now(now, today), { form = form.copy(seen = now) }, {}, {}) }
        compose.onNodeWithText(text(R.string.amount_less)).performScrollTo().performClick()
        now = changedByBo()
        field(R.string.percent).performTextReplacement("5")
        tapSave()
        compose.onNodeWithText(text(R.string.save_anyway)).assertIsDisplayed()
        assertSeen(R.string.changed_meanwhile)
        assertSeen(R.string.save_again)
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
        val entry = Samples.given("bo", 60)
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
    fun anUnlikelyTargetWeight() {
        show { AdultFormScreen(AdultForm(session, ada), Samples.ready(ada, today), { saves++ }, {}, {}) }
        field(R.string.target_weight).performTextReplacement("80")
        compose.onNodeWithText(text(R.string.activity_moderate)).performScrollTo().performClick()
        tapSave()
        assertSeen(R.string.target_is_meant)
        assertEquals(0, saves)
    }
}
