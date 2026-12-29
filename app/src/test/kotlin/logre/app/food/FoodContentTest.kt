package logre.app.food

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.R
import logre.app.data.Session
import logre.app.fedPuppy
import logre.app.ui.LogreTheme
import logre.domain.contact.Contact
import logre.domain.dog.Amount
import logre.domain.dog.DogRecord
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.MealSlots
import logre.domain.dog.Setting
import logre.domain.dog.SettingValue
import logre.domain.food.Food
import logre.domain.food.PlanChange
import logre.domain.food.savedMealSlots
import logre.domain.food.undoable
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Shows *Undo* and *Restore* exactly when the rule in :domain offers them. */
@RunWith(AndroidJUnit4::class)
class FoodContentTest {
    @get:Rule
    val compose = createComposeRule()

    private val now = Instant.parse("2026-12-28T12:00:00Z")
    private val hourAgo = now - Duration.ofHours(1)
    private val today = LocalDate.of(2026, 12, 28)
    private val puppy = fedPuppy("Ada", today)
    private val calls = mutableListOf<String>()
    private var state: FoodState by mutableStateOf(ready(puppy))

    private val actions =
        object : FoodActions {
            override fun tryAgain() = Unit

            override fun open(
                dogId: String,
                kind: FoodForm.Kind,
                food: Food?,
            ) = Unit

            override fun setDeleted(
                dogId: String,
                shown: Food,
                deleted: Boolean,
            ) {
                calls += "deleted ${shown.id} $deleted"
            }

            override fun undo(
                dogId: String,
                change: PlanChange,
            ) {
                calls += "undo ${change.id.substringBefore("@")}"
            }

            override fun confirmBag(
                dogId: String,
                shown: Food,
            ) = Unit
        }

    private fun ready(
        record: DogRecord,
        at: Instant = now,
    ) = FoodState.Ready(
        Session("ann", "home", ZoneId.of("Europe/Oslo")),
        record,
        today,
        sent = true,
        contact = Contact.UpToDate,
        undoable = record.undoable(today, at),
    )

    private fun DogRecord.with(
        value: SettingValue,
        deletedAt: Instant? = null,
    ) = copy(
        settings =
            settings + Setting("new", value, hourAgo, hourAgo, updatedAt = deletedAt ?: hourAgo, deletedAt = deletedAt),
    )

    @Before
    fun setUp() = compose.setContent { LogreTheme { FoodContent(state, false, actions, {}, {}) } }

    private fun text(
        @StringRes id: Int,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun assertShown(
        @StringRes id: Int,
        count: Int,
    ) = compose.onAllNodes(hasText(text(id))).assertCountEquals(count)

    private fun tap(
        @StringRes id: Int,
    ) = compose.onNodeWithText(text(id)).performScrollTo().performClick()

    @Test
    fun newMealsSayThatTheyApplyFromTomorrow() {
        assertShown(R.string.meals_from_tomorrow, 0)
        val slots = checkNotNull(puppy.savedMealSlots).slots.reversed()
        state = ready(puppy.with(MealSlots(slots)))
        assertShown(R.string.meals_from_tomorrow, 1)
    }

    /** Otherwise TalkBack reads the share as something of its own. */
    @Test
    fun aMealIsReadTogetherWithItsShare() {
        val breakfast = hasText(text(R.string.breakfast), substring = true)
        compose.onNode(breakfast and hasText("40", substring = true)).assertExists()
    }

    @Test
    fun sharesMealsAndTheAmountHaveUndoWhereTheyStand() {
        assertShown(R.string.undo, 0)
        val slots = checkNotNull(puppy.savedMealSlots).slots
        val meals = listOf(slots[0].copy(percent = 35), slots[1].copy(percent = 40)) + slots.drop(2)
        val shares = FoodMix(listOf(FoodPart("dry", 50), FoodPart("wet", 50)))
        for (value in listOf(Amount.Calculated(-10), shares, MealSlots(meals))) {
            state = ready(puppy.with(value))
            assertShown(R.string.undo, 1)
            tap(R.string.undo)
            assertEquals(listOf("undo new"), calls)
            calls.clear()
            state = ready(puppy.with(value), hourAgo + Duration.ofHours(48))
            assertShown(R.string.undo, 0)
        }
    }

    @Test
    fun anAmountThatWasUndoneHasRestore() {
        state = ready(puppy.with(Amount.Calculated(-10), deletedAt = now.minusSeconds(60)))
        assertShown(R.string.undo, 0)
        tap(R.string.restore)
        assertEquals(listOf("undo new"), calls)
    }

    @Test
    fun aDeletedFoodStaysWhereItWasForTwoDays() {
        val old = puppy.foods.last().copy(id = "old", name = "Old test", deleted = true, updatedAt = hourAgo)
        val record = puppy.copy(foods = puppy.foods + old)
        state = ready(record)
        assertShown(R.string.show_deleted_foods, 0)
        assertShown(R.string.food_is_deleted, 1)
        tap(R.string.restore)
        state = ready(record, hourAgo + Duration.ofHours(48))
        assertShown(R.string.restore, 0)
        tap(R.string.show_deleted_foods)
        tap(R.string.restore)
        assertEquals(listOf("deleted old false", "deleted old false"), calls)
    }
}
