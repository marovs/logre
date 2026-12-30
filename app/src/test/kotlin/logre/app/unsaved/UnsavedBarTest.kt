package logre.app.unsaved

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Timestamp
import logre.app.R
import logre.app.Samples
import logre.app.data.Unsaved
import logre.app.data.changedFields
import logre.app.data.fields
import logre.app.data.plain
import logre.app.ui.LogreTheme
import logre.app.ui.day
import logre.app.ui.time
import logre.domain.dog.Amount
import logre.domain.dog.BodyCheck
import logre.domain.dog.Dog
import logre.domain.dog.FoodChange
import logre.domain.dog.FoodMix
import logre.domain.dog.FoodPart
import logre.domain.dog.MealName
import logre.domain.dog.Sex
import logre.domain.dog.UsualMeal
import logre.domain.dog.Weight
import logre.domain.dog.decided
import logre.domain.meal.PlannedServing
import logre.domain.meal.Resolution
import logre.domain.unsaved.NotedWrite
import logre.domain.unsaved.RemovedFrom
import logre.domain.unsaved.UnknownLog
import logre.domain.unsaved.UnsavedLog
import logre.domain.unsaved.UnsavedLog.State
import logre.domain.unsaved.UnsavedLogs
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class UnsavedBarTest {
    @get:Rule
    val compose = createComposeRule()

    private val at = Instant.parse("2026-12-28T17:02:00Z")
    private val now = Timestamp(at)
    private val date = LocalDate.of(2026, 12, 28)
    private val stamps = mapOf("createdBy" to "ann", "createdAt" to now, "updatedBy" to "ann", "updatedAt" to now)
    private val calls = mutableListOf<String>()
    private var unsaved by mutableStateOf(Unsaved())

    @Before
    fun setUp() =
        compose.setContent {
            LogreTheme {
                UnsavedBar(unsaved, { calls += "again $it" }, {
                    calls +=
                        "forget $it"
                })
            }
        }

    private fun text(
        @StringRes id: Int,
        vararg arguments: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *arguments)

    private fun log(
        vararg writes: NotedWrite,
        state: State = State.LOST,
        dogName: String? = null,
    ) = UnsavedLog("id", "ann", "home", at, ZoneOffset.UTC, writes.toList(), state, dogName)

    private fun new(
        place: String,
        fields: Map<String, Any?>,
    ) = NotedWrite(
        "households/home/dogs/$place",
        NotedWrite.Kind.NEW,
        (fields + stamps).mapKeys { listOf(it.key) }.mapValues { it.value.plain() },
    )

    private fun changed(
        place: String,
        before: Map<String, Any?>,
        after: Map<String, Any?>,
    ) = new(place, changedFields(before, after)).copy(
        kind = NotedWrite.Kind.CHANGE,
        before = (before + stamps).filterValues { it != null }.mapValues { it.value.plain() },
    )

    private val entry =
        Samples.given("ann", 60, at).copy(
            planned = PlannedServing(emptyList(), MealName.Usual(UsualMeal.DINNER), 500, null, emptyList()),
        )

    private fun meal(vararg fields: Pair<List<String>, Any?>) =
        NotedWrite(
            "households/home/dogs/dog/meals/${date}_c",
            NotedWrite.Kind.CHANGE,
            mapOf(*fields).mapValues { it.value.plain() },
            before =
                mapOf("date" to "$date", "slotId" to "c", "entries" to mapOf("ann" to entry.fields(now).plain())),
        )

    private fun assertSaid(
        expected: String,
        log: UnsavedLog,
    ) {
        unsaved = Unsaved(UnsavedLogs(listOf(log)).told("ann"))
        compose.onAllNodesWithText(text(R.string.not_saved_one, expected)).assertCountEquals(1)
    }

    /** The first of them, after the second was written. */
    private fun noted(
        first: UnsavedLog,
        second: UnsavedLog,
    ) = UnsavedLogs(listOf(first)).noted(second.copy(id = "second")).logs.first()

    private val dinner = "Dinner ${day(date)}"
    private val given = "$dinner, given ${time(LocalTime.of(17, 2))}"

    @Test
    fun aTreatIsNamedWithWhatWasGiven() {
        val treat = Samples.treat("a", at)
        val whole = "Chew, 45 kcal, ${text(R.string.name_and_day, day(date), time(LocalTime.of(17, 2)))}"
        val fields = treat.fields()
        val details = fields.getValue("details") as Map<*, *>
        assertSaid(whole, log(new("dog/events/a", fields)))
        val more = fields + ("details" to details + ("kcal" to 90))
        val change = changed("dog/events/a", fields, more)
        assertSaid(text(R.string.log_changed, whole.replace("45", "90")), log(change))
    }

    @Test
    fun aNapAndAnActivityAreNamedWithHowLongTheyLasted() {
        val day = text(R.string.name_and_day, day(date), time(LocalTime.of(17, 2)))
        val nap = Samples.nap("a", at)
        val open = "Nap, not ended, $day"
        assertSaid(open, log(new("dog/events/a", nap.fields())))
        val over = "Nap, ${text(R.string.length_hours_and_minutes, 1, 5)}, $day"
        val ended = nap.copy(endedAt = at.plusSeconds(65 * 60))
        val end = changed("dog/events/a", nap.fields(), ended.fields())
        assertSaid(text(R.string.log_changed, over), log(end))
        assertSaid(
            text(R.string.log_changed, open),
            log(
                changed(
                    "dog/events/a",
                    ended.fields(),
                    nap.fields() + ("endedAt" to null),
                ),
            ),
        )
        val undone = changed("dog/events/a", nap.fields(), nap.copy(deletedAt = at).fields())
        assertSaid(text(R.string.undone_change, open), log(undone))
        assertSaid("Walk, $day", log(new("dog/events/b", Samples.walk("b", at).fields())))
    }

    @Test
    fun everyKindOfLogIsNamedInWordsAPersonKnows() {
        val fields = entry.fields(now).filterValues { it != null }
        val logged = mapOf("date" to "$date", "slotId" to "c", "entries" to mapOf("ann" to fields))
        val part =
            NotedWrite(
                "households/home/dogs/dog/meals/${date}_c",
                NotedWrite.Kind.PART,
                mapOf(
                    listOf("date") to "$date",
                    listOf("slotId") to "c",
                    listOf("entries", "ann") to logged.getValue("entries").let { (it as Map<*, *>)["ann"] }.plain(),
                ),
            )
        assertSaid(given, log(part))
        assertSaid("Ada: $given", log(part, dogName = "Ada"))
        assertSaid("$dinner: Eaten: about half", log(meal(listOf("entries", "ann", "eatenPercent") to 50)))
        assertSaid("Undone: $given", log(meal(listOf("entries", "ann", "deletedAt") to now)))
        val undo = meal(listOf("entries", "ann", "deletedAt") to now)
        assertSaid("Undone: $given", noted(log(part), log(undo)))
        assertSaid("Changed: $given", log(meal(listOf("entries", "ann", "doneBy") to "bo")))
        val same = Resolution(Resolution.Answer.SAME, setOf(entry.covered), "ann", at)
        assertSaid("$dinner: ${text(R.string.same_meal)}", log(meal(listOf("resolution") to same.fields())))

        val weight = Weight("w", 4_200, at, at)
        val kilos = text(R.string.kilos, "4.2")
        val known = weight.fields("ann", now)
        assertSaid("New weight: $kilos", log(new("dog/weights/w", known)))
        val refused = changed("dog/weights/w", known, weight.decided(false).fields("ann", now))
        assertSaid("$kilos: ${text(R.string.do_not_use_weight)}", log(refused))
        val deleted = changed("dog/weights/w", known, weight.copy(deleted = true).fields("ann", now))
        assertSaid("Deleted weight: $kilos", log(deleted))
        assertSaid("Deleted weight: $kilos", noted(log(new("dog/weights/w", known)), log(deleted)))

        val check = BodyCheck("b", 6, at, createdAt = at).fields()
        assertSaid("Body check, 6 of 9", log(new("dog/bodyChecks/b", check)))
        val removed = changed("dog/bodyChecks/b", check, check + ("deletedAt" to now))
        assertSaid("Undone: Body check, 6 of 9", log(removed))
        val restored = changed("dog/bodyChecks/b", check + ("deletedAt" to now), check + ("deletedAt" to null))
        assertSaid("Restored: Body check, 6 of 9", log(restored))

        val dry = Samples.dry.fields(now)
        assertSaid("New food: Dry test", log(new("dog/foods/dry", dry)))
        val edited = changed("dog/foods/dry", dry, Samples.dry.copy(name = "Other").fields(now))
        assertSaid("Changed food: Other", log(edited))
        val amount = new("dog/settings/a", Amount.Calculated(-10).fields() + ("effectiveFrom" to now))
        assertSaid(text(R.string.amount_percent_less, 10), log(amount))
        val change = FoodChange.Paused("wet", 40)
        val mix =
            new(
                "dog/settings/m",
                FoodMix(listOf(FoodPart("dry", 100, change))).fields() + ("effectiveFrom" to now),
            )
        val paused = text(R.string.change_paused_at, 40)
        assertSaid("${text(R.string.food_change)}: $paused", log(mix))
        val names = mapOf("dry" to "Dry test", "wet" to "Wet test")
        val named = text(R.string.food_change_from_to, "Dry test", "Wet test")
        assertSaid("$named: $paused", log(mix).copy(foodNames = names))
        val dog = Dog("dog", "Ada", date.minusYears(1), Sex.FEMALE, createdAt = at)
        assertSaid("New dog: Ada", log(new("dog", dog.fields()), amount, dogName = "Ada"))
        val renamed = changed("dog", dog.fields(), dog.copy(name = "Bea").fields())
        assertSaid("Changed dog: Bea", log(renamed, dogName = "Bea"))
        assertSaid("Changed dog: Bea, ${text(R.string.amount_percent_less, 10)}", log(renamed, amount, dogName = "Bea"))
        val older = changed("dog", dog.fields(), dog.copy(birthDate = date).fields())
        assertSaid("Changed dog: Ada, Date of birth: ${day(date)}", log(older, dogName = "Ada"))
        assertSaid(text(R.string.a_change), log(new("dog/later/x", mapOf("a" to 1))))
        assertSaid(text(R.string.a_change), log(new("dog/weights/w", mapOf("grams" to "x"))).copy(dogName = null))
    }

    @Test
    fun aListThatCannotBeReadIsNotSilent() {
        unsaved = Unsaved(isUnreadable = true)
        assertShown(R.string.unsaved_unreadable, 1)
        assertShown(R.string.see, 0)
    }

    private fun touchFirstRemove() {
        val button = compose.onAllNodesWithText(text(R.string.remove_from_list))[0].fetchSemanticsNode()
        val at = button.boundsInRoot.center
        val now = SystemClock.uptimeMillis()
        compose.runOnUiThread {
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(now, now, action, at.x, at.y, 0)
                (button.root as ViewRootForTest).view.dispatchTouchEvent(event)
                event.recycle()
            }
        }
        compose.waitForIdle()
    }

    private fun pass() = SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + 1_000)

    @Test
    fun aSecondTapOnRemoveDoesNotHitWhatMovesUp() {
        val lost = log(new("dog/foods/dry", Samples.dry.fields(now)))
        val unknown = listOf(UnknownLog("x"))
        val next = UnsavedLogs(listOf(lost.copy(id = "next"))).told("ann")
        unsaved = Unsaved(UnsavedLogs(listOf(lost)).told("ann") + next, unknown)
        tap(R.string.see)
        assertShown(R.string.remove_from_list, 3)
        pass()
        touchFirstRemove()
        unsaved = Unsaved(next, unknown)
        touchFirstRemove()
        assertEquals(listOf("forget id"), calls)
        pass()
        touchFirstRemove()
        unsaved = Unsaved(unknown = unknown)
        touchFirstRemove()
        assertEquals(listOf("forget id", "forget next"), calls)
        pass()
        touchFirstRemove()
        assertEquals(listOf("forget id", "forget next", "forget x"), calls)
    }

    @Test
    fun whatThePhoneWillNeverReadIsShownUntilAPersonRemovesIt() {
        val named = UnknownLog("x", "Ada", at.atZone(ZoneOffset.UTC))
        unsaved = Unsaved(unknown = listOf(named, UnknownLog("y")))
        assertShown(R.string.unsaved_unknown, 1)
        assertShown(R.string.unsaved_unreadable, 0)
        tap(R.string.see)
        assertShown(R.string.unknown_title, 1)
        assertShown(R.string.not_saved_help, 0)
        assertShown(R.string.unknown_help, 2)
        assertShown(R.string.unknown_log, 1)
        compose.onNodeWithText("Ada: ${text(R.string.a_change)}").assertExists()
        compose.onNodeWithText(text(R.string.logged_on, day(date), time(LocalTime.of(17, 2)))).assertExists()
        assertShown(R.string.try_again, 0)
        compose.onAllNodesWithText(text(R.string.remove_from_list))[1].performClick()
        assertEquals(listOf("forget y"), calls)

        val lost = log(new("dog/foods/dry", Samples.dry.fields(now)))
        unsaved = Unsaved(UnsavedLogs(listOf(lost)).told("ann"), listOf(named))
        val both = text(R.string.not_saved_one, "New food: Dry test") + "\n" + text(R.string.unsaved_unknown_too)
        compose.onNodeWithText(both).assertExists()
        assertShown(R.string.not_saved_title, 1)
        assertShown(R.string.unknown_title, 1)
        assertShown(R.string.try_again, 1)
        assertShown(R.string.remove_from_list, 2)
    }

    private fun tap(
        @StringRes id: Int,
    ) = compose.onNodeWithText(text(id)).performClick()

    private fun assertShown(
        @StringRes id: Int,
        count: Int,
    ) = compose.onAllNodesWithText(text(id)).assertCountEquals(count)

    @Test
    fun nothingIsSaidWhileALogIsOnItsWay() {
        unsaved =
            Unsaved(
                UnsavedLogs(listOf(log(new("dog/foods/dry", Samples.dry.fields(now)), state = State.SENT))).told("ann"),
            )
        assertShown(R.string.see, 0)
    }

    @Test
    fun aLostLogCanBeSentAgainOrTakenOffTheListUnlessThatWouldDoNoGood() {
        val lost = log(new("dog/foods/dry", Samples.dry.fields(now)))
        unsaved = Unsaved(UnsavedLogs(listOf(lost)).told("ann"))
        tap(R.string.see)
        assertShown(R.string.try_again_help, 1)
        tap(R.string.try_again)
        tap(R.string.remove_from_list)
        assertEquals(listOf("again id", "forget id"), calls)

        unsaved = Unsaved(UnsavedLogs(listOf(lost.copy(state = State.AGAIN))).told("ann"))
        assertShown(R.string.is_sent_again, 1)
        assertShown(R.string.try_again, 0)
        assertShown(R.string.remove_from_list, 0)
        unsaved = Unsaved(UnsavedLogs(listOf(lost.copy(state = State.SENT))).told(null))
        assertShown(R.string.not_saved_signed_out, 1)
        assertShown(R.string.try_again, 0)
        assertShown(R.string.remove_from_list, 1)
        unsaved = Unsaved(UnsavedLogs(listOf(lost.copy(state = State.OVERTAKEN))).told("ann"))
        assertShown(R.string.not_saved_overtaken, 1)
        assertShown(R.string.try_again, 0)
        assertShown(R.string.remove_from_list, 1)
        unsaved = Unsaved(UnsavedLogs(listOf(lost), setOf(RemovedFrom("ann", "home"))).told("ann"))
        assertShown(R.string.not_saved_removed, 1)
        assertShown(R.string.try_again, 0)
        assertShown(R.string.try_again_help, 0)
        unsaved = Unsaved(UnsavedLogs(listOf(lost), setOf(RemovedFrom("ann", "elsewhere"))).told("ann"))
        assertShown(R.string.try_again, 1)
        unsaved = Unsaved(UnsavedLogs(listOf(lost, lost.copy(id = "other"))).told("ann"))
        assertShown(R.string.try_again, 2)
        tap(R.string.close)
        assertShown(R.string.try_again, 0)
    }
}
