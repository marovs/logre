package logre.app.dog

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.R
import logre.app.Samples
import logre.app.data.Session
import logre.app.ui.LOGRES_DOG
import logre.app.ui.LogreTheme
import logre.app.ui.day
import logre.domain.contact.Contact
import logre.domain.contact.LastContact
import logre.domain.contact.PageState
import logre.domain.dog.AdultWeight
import logre.domain.dog.AdultWeightQuestion
import logre.domain.dog.Dog
import logre.domain.dog.DogRecord
import logre.domain.dog.Growth
import logre.domain.dog.LifeStage
import logre.domain.dog.Setting
import logre.domain.dog.Sex
import logre.domain.dog.UsedBefore
import logre.domain.dog.Weight
import logre.domain.dog.WeightDraft
import logre.domain.dog.WeightOutcome
import logre.domain.dog.WeightQuestion
import logre.domain.dog.decided
import logre.domain.dog.growthAt
import logre.domain.food.PlanChange
import logre.domain.food.Undoable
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
class DogContentTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 28)
    private val session = Session("ann", "home", ZoneOffset.UTC)
    private val calls = mutableListOf<String>()

    private val actions =
        object : DogActions {
            override fun tryAgain() = record("again")

            override fun select(dogId: String) = record("select $dogId")

            override fun startAdding() = record("add")

            override fun startEditing(
                dogId: String,
                reviewsAdultWeight: Boolean,
            ) = record("edit $dogId $reviewsAdultWeight")

            override fun log(
                dogId: String,
                weightId: String,
                draft: WeightDraft,
            ) = record("log ${draft.kilos}").also { loggedId = weightId }

            override fun startCorrecting(
                dogId: String,
                weightId: String,
            ) = record("correct $weightId")

            override fun setDeleted(
                dogId: String,
                shown: Weight,
                deleted: Boolean,
            ) = record("deleted ${shown.id} $deleted")

            override fun decide(
                dogId: String,
                shown: Weight,
                use: Boolean,
            ) = record("decide ${shown.id} $use")

            override fun answer(
                dogId: String,
                question: WeightQuestion,
                use: Boolean,
            ) = record("answer ${question.weightId} $use")

            override fun undo(
                dogId: String,
                change: PlanChange.ByWeight,
            ) = record("undo ${change.weight.id}")

            override fun keepAdultWeight(dogId: String) = record("keep $dogId")

            override fun closeNotice() = record("close notice")

            override fun closeKept() = record("close kept")

            private fun record(call: String) {
                calls += call
            }
        }

    private fun at(daysAgo: Long) = today.minusDays(daysAgo).atTime(12, 0).toInstant(ZoneOffset.UTC)

    private fun weight(
        id: String,
        grams: Int,
        daysAgo: Long,
    ) = Weight(id, grams, at(daysAgo), at(daysAgo))

    private val first = weight("first", 3_800, 14)
    private val used = weight("used", 4_300, 7)
    private val settings =
        listOf(
            Setting("range", AdultWeight(7_000, 9_000), at(14), at(14)),
            Setting("stage", LifeStage.Puppy, at(14), at(14)),
        )

    private fun ready(vararg weights: Weight): DogPage {
        val dog = Dog("dog", "Test", today.minusWeeks(15), Sex.FEMALE, createdAt = at(14))
        return DogPage(
            session = session,
            dogs = listOf(dog),
            shown = DogRecord(dog, weights.toList(), settings, ZoneOffset.UTC),
            adultWeightQuestions = emptySet(),
            today = today,
            sent = true,
            contact = Contact.UpToDate,
            incomplete = false,
        )
    }

    private var state: DogPage by mutableStateOf(ready(first, used))
    private var failure: PageState<Nothing>? by mutableStateOf(null)
    private var showsWeights by mutableStateOf(false)
    private var refused by mutableStateOf(false)
    private var notice: DogNotice? by mutableStateOf(null)
    private var kept: KeptWeight? by mutableStateOf(null)
    private var loggedId: String? = null
    private var logged: (@Composable () -> Unit)? by mutableStateOf(null)

    @Before
    fun setUp() =
        compose.setContent {
            LogreTheme {
                val other = logged
                if (other != null) {
                    other()
                } else {
                    val news = DogNews(notice, kept)
                    val join = { calls += "join" }
                    if (showsWeights) {
                        WeightContent(failure ?: PageState.Ready(state), refused, news, actions, onBack = {}, join)
                    } else {
                        DogContent(
                            failure ?: PageState.Ready(state),
                            refused,
                            news,
                            actions,
                            { calls += "weight" },
                            { calls += "food $it" },
                            { calls += "body $it" },
                            join,
                        )
                    }
                }
            }
        }

    private fun text(
        @StringRes id: Int,
        vararg arguments: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *arguments)

    private fun assertShown(
        text: String,
        count: Int = 1,
    ) = compose.onAllNodes(hasText(text)).assertCountEquals(count)

    private fun tap(
        @StringRes id: Int,
    ) = compose.onNodeWithText(text(id)).performScrollTo().performClick()

    private fun assertOnlyWarning(
        @StringRes expected: Int?,
    ) {
        val warnings =
            listOf(
                R.string.not_synced,
                R.string.others_may_have_changed,
                R.string.dog_not_saved,
                R.string.dog_incomplete,
                R.string.settings_missing,
                R.string.dog_not_here,
                R.string.cannot_start,
                R.string.access_lost,
                R.string.no_storage,
            )
        for (warning in warnings) {
            val shown = compose.onAllNodes(hasText(text(warning), substring = true))
            shown.assertCountEquals(if (warning == expected) 1 else 0)
        }
    }

    @Test
    fun nothingMovesWhateverIsSaidAboutContact() {
        fun place() = compose.onNodeWithText(text(R.string.log_weight)).fetchSemanticsNode().positionInRoot
        val ready = ready(first, used)
        state = ready
        val before = place()
        val lasts =
            listOf(LastContact.At(Instant.parse("2026-05-28T22:48:00Z")), LastContact.Never, LastContact.Unknown)
        for (contact in lasts.flatMap { listOf(Contact.NotUpToDate(it), Contact.Checking(it)) } + Contact.UpToDate) {
            for (sent in listOf(true, false)) {
                state = ready.copy(contact = contact, sent = sent)
                assertEquals("$contact, $sent", before, place())
            }
        }
    }

    @Test
    fun eachProblemHasItsOwnWarning() {
        val ready = ready(first, used)
        assertOnlyWarning(null)
        state = ready.copy(sent = false)
        assertOnlyWarning(R.string.not_synced)
        state = ready.copy(contact = Samples.outOfDate)
        assertOnlyWarning(R.string.others_may_have_changed)
        state = ready.copy(incomplete = true)
        assertOnlyWarning(R.string.dog_incomplete)
        state = ready.copy(shown = ready.shown?.copy(settings = emptyList()))
        assertOnlyWarning(R.string.settings_missing)
        assertShown(text(R.string.log_weight), 0)
        assertShown(text(R.string.about_dog, "Test"))
        failure = PageState.CannotStart
        assertOnlyWarning(R.string.cannot_start)
        failure = PageState.AccessLost
        assertOnlyWarning(R.string.access_lost)
        tap(R.string.have_invite)
        assertEquals(listOf("join"), calls)
        failure = PageState.NoStorage
        assertOnlyWarning(R.string.no_storage)
        failure = null
        state = ready
        refused = true
        assertOnlyWarning(R.string.dog_not_saved)
    }

    @Test
    fun aPuppysLossAsksForANewWeighingAndAVet() {
        state = ready(first, used, weight("low", 4_000, 1))
        assertShown(text(R.string.weight_needs_answer))
        assertShown(text(R.string.question_lower, text(R.string.kilos, "4.0"), text(R.string.kilos, "4.3")))
        tap(R.string.yes_use_it)
        tap(R.string.no_it_is_wrong)
        assertEquals(listOf("answer low true", "answer low false"), calls)
    }

    @Test
    fun theRowsOpenWhatTheySayForTheDogThatIsShown() {
        tap(R.string.food_and_meals)
        tap(R.string.weight_and_growth)
        compose.onNodeWithText(text(R.string.about_dog, "Test")).performScrollTo().performClick()
        assertEquals(listOf("food dog", "weight", "edit dog false"), calls)
    }

    /** A weight is logged on the first page and changed on the other, so whoever did it must see it at once. */
    @Test
    fun whatNeedsAnAnswerIsSeenOnBothPagesWithoutScrolling() {
        val question = text(R.string.weight_needs_answer)
        for (isOnWeights in listOf(false, true)) {
            showsWeights = isOnWeights
            state = ready(first, used, weight("low", 4_000, 1))
            compose.onNodeWithText(question).assertIsDisplayed()
            compose.onNodeWithText(text(R.string.no_it_is_wrong)).assertIsDisplayed()
            state = ready(first, used).copy(adultWeightQuestions = AdultWeightQuestion.entries.toSet())
            compose.onNodeWithText(text(R.string.adult_weight_question)).assertIsDisplayed()
            state = ready(first, used)
            kept = KeptWeight("dog", used, WeightOutcome.HELD_UNUSUAL_GAIN)
            compose.onNodeWithText(question).assertIsDisplayed()
            kept = null
        }
    }

    @Test
    fun theFirstPageSaysHowTheDogGrows() {
        val growth = checkNotNull(ready(first, used).shown).run { checkNotNull(growthAt(used)) }
        assertEquals(Growth.Position.WITHIN, growth.position)
        val expected =
            text(R.string.growth_within, "").substringBefore(",")
        compose.onAllNodes(hasText(expected, substring = true)).assertCountEquals(1)
    }

    @Test
    fun theWeightCanBeTypedAtOnce() {
        tap(R.string.log_weight)
        compose.onNode(hasSetTextAction() and hasText(text(R.string.weight))).assertIsFocused()
    }

    @Test
    fun aKeptWeightIsAskedAboutOnlyWhileItIsStillUsed() {
        val question = text(R.string.kept_gain, text(R.string.kilos, "4.3"))
        kept = KeptWeight("dog", used, WeightOutcome.HELD_UNUSUAL_GAIN)
        assertShown(question)
        assertShown(text(R.string.weight_needs_answer))
        tap(R.string.no_it_is_wrong)
        tap(R.string.yes_it_is_right)
        assertEquals(listOf("decide used false", "close kept"), calls)
        state = ready(first, used.copy(grams = 4_400))
        assertShown(question, 0)
        state = ready(first)
        assertShown(question, 0)
    }

    @Test
    fun theAdultWeightCanBeKeptOrChanged() {
        state = ready(first, used).copy(adultWeightQuestions = AdultWeightQuestion.entries.toSet())
        for (reason in listOf(R.string.adult_weight_month, R.string.adult_weight_outside, R.string.adult_weight_near)) {
            assertShown(text(reason))
        }
        tap(R.string.still_right)
        tap(R.string.change)
        assertEquals(listOf("keep dog", "edit dog true"), calls)
    }

    @Test
    fun aDeletedWeightCanBeBroughtBackLater() {
        showsWeights = true
        state = ready(first, used.copy(deleted = true))
        assertShown(text(R.string.weight_is_deleted), 0)
        assertShown(text(R.string.restore), 0)
        tap(R.string.show_deleted)
        assertShown(text(R.string.weight_is_deleted))
        tap(R.string.restore)
        assertEquals(listOf("deleted used false"), calls)
    }

    @Test
    fun aWeightThatWasJustDeletedStaysWhereItWasWithRestore() {
        showsWeights = true
        state = ready(first, used.copy(deleted = true)).copy(undoable = Undoable(deletedIds = setOf("used")))
        assertShown(text(R.string.show_deleted), 0)
        assertShown(text(R.string.weight_is_deleted))
        tap(R.string.restore)
        assertEquals(listOf("deleted used false"), calls)
    }

    @Test
    fun undoStandsOnTheWeightAlsoAfterTheNoticeIsClosed() {
        showsWeights = true
        val undo = text(R.string.undo)
        notice = DogNotice("dog", first, used, saved = used)
        assertShown(undo, 0)
        notice = null
        val change =
            PlanChange.ByWeight(
                used,
                UsedBefore(grams = first.grams, at = used.createdAt, by = null),
                null,
                null,
            )
        state = ready(first, used).copy(undoable = Undoable(listOf(change)))
        val what = text(R.string.label_and_value, day(today.minusDays(7)), text(R.string.kilos, "4.3"))
        compose
            .onNodeWithContentDescription(
                undo,
                substring = true,
            ).assertContentDescriptionContains(what, substring = true)
        tap(R.string.undo)
        assertEquals(listOf("undo used"), calls)
    }

    @Test
    fun aChangedWeightIsTypedAfterTheOldOne() {
        showsWeights = true
        val row = text(R.string.label_and_value, day(today.minusDays(7)), text(R.string.kilos, "4.3"))
        compose.onNodeWithText(row).performScrollTo().performClick()
        tap(R.string.change)
        assertEquals(listOf("correct used"), calls)
        logged = {
            val form = WeightForm(session, today, "dog", "Test", used)
            CorrectWeight(form, state.shown, today, {}, {}, {})
        }
        val field = compose.onNode(hasSetTextAction() and hasText(text(R.string.weight)))
        field.assertIsFocused().performTextInput("5")
        compose.onNode(hasSetTextAction()).assertTextContains("4.35")
    }

    @Test
    fun ofTwoWeightsFromTheSameTimeTheLastOneStandsFirst() {
        showsWeights = true
        val early = weight("early", 4_100, 5)
        state = ready(first, early, early.copy(id = "late", grams = 4_200, createdAt = at(4)))

        fun top(kilos: String) =
            compose
                .onNodeWithText(text(R.string.label_and_value, day(today.minusDays(5)), text(R.string.kilos, kilos)))
                .fetchSemanticsNode()
                .positionInRoot.y
        assertTrue(top("4.2") < top("4.1"))
    }

    @Test
    fun anOpenDialogIsNotPassedOnToAnotherDog() {
        tap(R.string.log_weight)
        assertShown(text(R.string.log_weight_for, "Test"))
        val other = ready(first, used)
        val dog = other.dogs.single().copy(id = "other", name = "Other")
        state = other.copy(dogs = listOf(dog), shown = other.shown?.copy(dog = dog))
        assertShown(text(R.string.log_weight_for, "Test"), 0)
        assertShown(text(R.string.log_weight_for, "Other"), 0)
    }

    /** The page shows what is stored, and what is on its way there counts as saved. */
    @Test
    fun aDialogThatComesBackAfterItsWeightWasStoredCloses() {
        val before = ready(first, used)
        val dialog = text(R.string.log_weight_for, "Test")
        var saved by mutableStateOf(SaveableStateRegistry(null) { true })
        var weights by mutableStateOf(listOf(first, used))
        var isEnded by mutableStateOf(false)
        logged = {
            CompositionLocalProvider(LocalSaveableStateRegistry provides saved) {
                val expected = checkNotNull(before.shown).copy(weights = weights)
                val now = before.copy(expected = expected)
                if (!isEnded) DogContent(PageState.Ready(now), false, DogNews(), actions, {}, {}, {}, {})
            }
        }
        compose.onNodeWithText(text(R.string.log_weight)).performClick()
        assertShown(dialog)
        compose.onNode(hasSetTextAction() and hasText(text(R.string.weight))).performTextReplacement("4.4")
        val noted =
            compose.runOnIdle {
                saved.performSave().mapValues { (_, values) ->
                    values.map { if (it is MutableState<*>) mutableStateOf(it.value) else it }
                }
            }
        compose.onNodeWithText(text(R.string.save)).performClick()
        assertShown(dialog, 0)
        isEnded = true
        compose.runOnIdle { saved = SaveableStateRegistry(noted) { true } }
        isEnded = false
        assertShown(dialog)
        weights = weights + weight(checkNotNull(loggedId), 4_400, 0)
        assertShown(dialog, 0)
        weights = listOf(first, used)
        assertShown(dialog, 0)
    }

    @Test
    fun missingSettingsMayBeEnteredOnlyWhenTheServerSaysTheyAreMissing() {
        val without = ready(first, used).run { copy(shown = shown?.copy(settings = emptyList())) }
        state = without.copy(contact = Samples.outOfDate)
        assertShown(text(R.string.dog_not_here))
        assertShown(text(R.string.settings_missing), 0)
        assertShown(text(R.string.about_dog, "Test"), 0)
        state = without.copy(incomplete = true)
        assertOnlyWarning(R.string.dog_incomplete)
        assertShown(text(R.string.about_dog, "Test"), 0)
    }

    @Test
    fun anEmptyListFromThePhoneMayBeOld() {
        val none = ready().copy(dogs = emptyList(), shown = null)
        state = none.copy(contact = Samples.outOfDate)
        assertShown(text(R.string.no_dogs_here))
        assertShown(text(R.string.no_dog_yet), 0)
        state = none
        assertShown(text(R.string.no_dog_yet))
    }

    @Test
    fun logresDogIsNeverBesideAWarning() {
        val none = ready().copy(dogs = emptyList(), shown = null)
        val dogs = compose.onAllNodesWithTag(LOGRES_DOG)
        state = none
        dogs.assertCountEquals(1)
        for (warned in listOf(
            none.copy(sent = false),
            none.copy(contact = Samples.outOfDate),
            none.copy(incomplete = true),
        )) {
            state = warned
            dogs.assertCountEquals(0)
        }
        state = none
        refused = true
        dogs.assertCountEquals(0)
    }

    @Test
    fun aDogOnItsWayIsNamedAndNobodyIsToldThatThereAreNone() {
        val none = ready().copy(dogs = emptyList(), shown = null, sent = false)
        state = none.copy(coming = ready().dogs)
        assertShown(text(R.string.being_saved, "Test"))
        assertShown(text(R.string.no_dog_yet), 0)
        tap(R.string.add_another_dog)
        assertEquals(listOf("add"), calls)
    }

    @Test
    fun weightsAfterTheChartEndsAreMentioned() {
        showsWeights = true
        assertShown(text(R.string.growth_chart_ends), 0)
        val dog = ready(first, used)
        val older = dog.shown?.run { copy(dog = this.dog.copy(birthDate = today.minusWeeks(60))) }
        state = dog.copy(shown = older?.run { copy(weights = listOf(used.decided(true))) })
        assertShown(text(R.string.growth_chart_ends))
    }
}
