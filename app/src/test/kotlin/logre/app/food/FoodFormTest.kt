package logre.app.food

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
import logre.app.R
import logre.app.data.Session
import logre.app.fedPuppy
import logre.app.ui.LogreTheme
import logre.app.ui.Now
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.Setting
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** What a form says when the thing it changes is no longer as it was shown. */
@RunWith(AndroidJUnit4::class)
class FoodFormTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 28)
    private val at = Instant.parse("2026-12-28T17:00:00Z")
    private val session = Session("ann", "home", ZoneOffset.UTC)
    private val stored = fedPuppy("Ada", today)
    private var now by mutableStateOf(stored)

    private fun assertShown(
        @StringRes text: Int,
        times: Int,
    ) = compose
        .onAllNodesWithText(text(text).substringBefore("%1"), substring = true)
        .assertCountEquals(times)

    private fun text(
        @StringRes id: Int,
    ) = ApplicationProvider
        .getApplicationContext<Context>()
        .resources
        .getText(id)
        .toString()

    private fun DogRecord.amount(
        percent: Int,
        by: String,
        at: Instant,
    ) = copy(settings = settings + Setting(by, Amount.Calculated(percent), at, at, updatedBy = by))

    private fun assertTold(
        @StringRes text: Int?,
    ) {
        for (each in listOf(R.string.changed_meanwhile, R.string.changed_by_myself, R.string.earlier_not_saved)) {
            assertShown(each, if (each == text) 1 else 0)
        }
    }

    @Test
    fun anAmountTellsWhoChangedItAndWhenMyOwnChangeWasNotSaved() {
        val mine = stored.amount(-10, "ann", at)
        val form = FoodForm(FoodForm.Kind.AMOUNT, session, mine, today)
        now = mine
        compose.setContent { LogreTheme { AmountForm(form, Now(now, today), {}, {}, {}) } }
        assertTold(null)
        now = stored
        assertTold(R.string.earlier_not_saved)
        assertShown(R.string.save_again, 1)
        now = mine.amount(5, "bo", at.plusSeconds(1))
        assertTold(R.string.changed_meanwhile)
        now = mine.copy(settings = mine.settings.dropLast(1)).amount(5, "ann", at.plusSeconds(1))
        assertTold(R.string.changed_by_myself)
    }

    @Test
    fun aFoodSaysThatEverythingShownIsSavedOnlyWhenMyOwnChangeWasLost() {
        val old = stored.foods.first()

        fun DogRecord.dry(
            kcal: Int,
            by: String,
            at: Instant,
        ) = copy(foods = listOf(old.copy(kcalPerKg = kcal, updatedAt = at, updatedBy = by)) + foods.drop(1))
        val mine = stored.dry(3_900, "ann", at)
        val form = FoodForm(FoodForm.Kind.FOOD, session, mine, today, mine.foods.first(), under = setOf(old))
        now = mine
        compose.setContent { LogreTheme { FoodFields(form, Now(now, today), {}, { _, _, _ -> }, {}, {}) } }
        assertTold(null)
        now = mine.dry(4_200, "ann", at)
        assertTold(R.string.changed_meanwhile)
        assertShown(R.string.only_yours_saved, 1)
        now = mine.dry(4_000, "bo", at.plusSeconds(1))
        assertTold(R.string.changed_meanwhile)
        assertShown(R.string.only_yours_saved, 1)
        now =
            stored
                .dry(
                    4_300,
                    "ann",
                    old.updatedAt,
                ).run { copy(foods = foods.map { it.copy(updatedBy = old.updatedBy) }) }
        assertTold(R.string.changed_meanwhile)
        assertShown(R.string.only_yours_saved, 1)
        now = stored
        assertTold(R.string.earlier_not_saved)
        assertShown(R.string.only_yours_saved, 0)
        assertShown(R.string.save_again, 1)
    }
}
