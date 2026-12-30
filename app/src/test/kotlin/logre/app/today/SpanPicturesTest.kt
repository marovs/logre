package logre.app.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.flowOf
import logre.app.Frame
import logre.app.Part
import logre.app.PartBar
import logre.app.Samples
import logre.app.data.LogKeeper
import logre.app.data.Unsaved
import logre.app.recordingActions
import logre.app.ui.LogreTheme
import logre.app.ui.PartSheet
import logre.app.ui.PhoneSetup
import logre.app.ui.Pictures
import logre.domain.contact.Contact
import logre.domain.contact.LastContact
import logre.domain.contact.PageState
import logre.domain.event.Event
import logre.domain.event.EventToLog
import logre.domain.event.ExerciseKind
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** The sheets and the pages for sleep and activity, and what Today says about them, with made-up people and dogs. */
@RunWith(ParameterizedRobolectricTestRunner::class)
internal class SpanPicturesTest(
    setup: PhoneSetup,
) : Pictures(setup) {
    override val withFields = setOf("nap-new", "nap-changed", "activity-new", "activity-correct")

    private val today = LocalDate.of(2026, 12, 28)
    private val ada = Samples.puppy(today, ZoneOffset.UTC, "Ada")
    private val now = Instant.parse("2026-12-28T14:00:00Z")

    private fun ago(minutes: Long) = now.minusSeconds(minutes * 60)

    private val nap = Samples.nap("nap", ago(40))
    private val bos = Samples.nap("bos", ago(25), by = "bo")
    private val naps =
        listOf(
            Samples.nap("over", ago(300), ago(130), by = "bo", note = "On the sofa"),
            Samples.nap("undone", ago(400), ago(380), deletedAt = ago(1)),
            Samples.nap("night", ago(16 * 60), ago(7 * 60)),
        )
    private val walks =
        listOf(
            Samples.walk("walk", ago(100), ago(60), by = "bo"),
            Samples.walk("training", ago(500), kind = ExerciseKind.TRAINING, note = "Sit and stay"),
        )
    private val actions = recordingActions { }

    private fun ready(events: List<Event>) =
        Samples.ready(ada, today) { copy(events = ShownEvents(events).at(this@SpanPicturesTest.now)) }

    private fun form(before: Event? = null) =
        EventForm(
            ready(naps).session,
            ada.dog.id,
            "Ada",
            EventToLog("new", before, before?.startedAt ?: now, "ann", ZoneOffset.UTC, before?.endedAt ?: now),
            isPage = true,
        )

    private val nothingLost =
        object : LogKeeper {
            override fun observe() = flowOf(Unsaved())

            override fun tryAgain(id: String) = Unit

            override fun forget(id: String) = Unit
        }

    private fun today(
        id: String,
        state: TodayPage,
        nap: EventForm? = null,
        exercise: EventForm? = null,
    ) = PartSheet(id, id, isWindow = true) {
        Frame(nothingLost, { PartBar(Part.TODAY, "Ada") {} }) {
            TodayContent(PageState.Ready(state), false, actions, {}, {}, {}, nap = nap, exercise = exercise)
        }
    }

    private fun list(
        id: String,
        state: TodayPage,
        content: @Composable (
            TodayPage,
            ShownDay,
            TodayActions,
        ) -> Unit = { page, shown, all -> SleepLog(page, shown, all) },
    ) = PartSheet(id, id) {
        Column(Modifier.padding(LogreTheme.spacing.l), Arrangement.spacedBy(LogreTheme.spacing.m)) {
            val shown = checkNotNull(state.shown)
            content(state, shown, actions)
        }
    }

    private fun napPage(
        id: String,
        form: EventForm,
        state: TodayPage? = ready(naps),
    ) = PartSheet(id, id, isWindow = true) { NapFormScreen(form, state, actions.naps) {} }

    private fun exercisePage(
        id: String,
        form: EventForm,
    ) = PartSheet(id, id, isWindow = true) { ExerciseFormScreen(form, ready(walks), actions.exercises) {} }

    @Test
    fun lookAndWorkAsDecided() {
        val old = Contact.NotUpToDate(LastContact.At(ago(60)))
        val sheet = form().copy(isPage = false)
        val ended = nap.copy(endedAt = ago(5), updatedAt = now, updatedBy = "bo")
        assertLookAndWorkAsDecided(
            listOf(
                today("nap-sheet", ready(naps + nap + bos), nap = sheet),
                today("nap-sheet-forgotten", ready(naps + nap.copy(startedAt = ago(2_000))), nap = sheet),
                today("activity-sheet", ready(walks), exercise = sheet),
                list("nap-asleep", ready(naps + nap)),
                list("nap-awake", ready(naps)),
                list("nap-two-open", ready(naps + nap + bos)),
                list("nap-forgotten", ready(listOf(nap.copy(startedAt = ago(2_000))))),
                list("nap-offline", ready(naps).copy(contact = old)),
                list("nap-ahead", ready(naps + nap.copy(startedAt = ago(-120)))),
                list("activity-list", ready(walks)) { page, shown, all -> ExerciseLog(page, shown, all) },
                list("activity-offline", ready(walks).copy(contact = old)) { page, shown, all ->
                    ExerciseLog(page, shown, all)
                },
                napPage("nap-new", form()),
                napPage("nap-changed", form(nap), ready(naps + ended)),
                exercisePage("activity-new", form()),
                exercisePage("activity-correct", form(walks[0])),
            ),
        )
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun setups() =
            listOf(
                arrayOf(PhoneSetup("nb", isDark = false, fontScale = 1f)),
                arrayOf(PhoneSetup("en", isDark = true, fontScale = 1f)),
                arrayOf(PhoneSetup("nb", isDark = true, fontScale = 2f, width = 360)),
            )
    }
}
