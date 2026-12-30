package logre.app.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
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
import logre.domain.event.Stool
import logre.domain.event.Toilet
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** The sheet and the page for a trip, and what Today says about the trips, with made-up people and dogs. */
@RunWith(ParameterizedRobolectricTestRunner::class)
internal class TripPicturesTest(
    setup: PhoneSetup,
) : Pictures(setup) {
    override val withFields = setOf("trip-new", "trip-changed", "trip-waits")

    private val today = LocalDate.of(2026, 12, 28)
    private val ada = Samples.puppy(today, ZoneOffset.UTC, "Ada")
    private val now = Instant.parse("2026-12-28T14:00:00Z")
    private val nothing = Toilet(pee = false, poop = false)
    private val poo = Toilet(pee = true, poop = true, stool = Stool.SOFT)
    private val trips =
        listOf(
            Samples.trip("nothing", now.minusSeconds(130 * 60), nothing),
            Samples.trip("poo", now.minusSeconds(290 * 60), poo, by = "bo", note = "By the gate"),
            Samples.trip("undone", now.minusSeconds(400 * 60), by = "bo", deletedAt = now.minusSeconds(60)),
            Samples.trip("hall", now.minusSeconds(20 * 3_600), Toilet(pee = true, poop = false, accident = true)),
        )
    private val actions = recordingActions { }

    private fun ready(trips: List<Event>) =
        Samples.ready(ada, today) { copy(events = ShownEvents(trips).at(this@TripPicturesTest.now)) }

    private fun form(before: Event? = null) =
        EventForm(
            ready(trips).session,
            ada.dog.id,
            "Ada",
            EventToLog("new", before, before?.startedAt ?: now, "ann", ZoneOffset.UTC),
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
        form: EventForm? = null,
    ) = PartSheet("trip-$id", id, isWindow = true) {
        Frame(nothingLost, { PartBar(Part.TODAY, "Ada") {} }) {
            TodayContent(PageState.Ready(state), false, actions, {}, {}, {}, trip = form)
        }
    }

    private fun list(
        id: String,
        state: TodayPage,
    ) = PartSheet("trip-$id", id) {
        Column(Modifier.padding(LogreTheme.spacing.l), Arrangement.spacedBy(LogreTheme.spacing.m)) {
            val shown = checkNotNull(state.shown)
            TripLog(state, shown, actions)
            TreatLog(state, shown, actions)
        }
    }

    private fun page(
        id: String,
        form: EventForm,
        state: TodayPage? = ready(trips),
    ) = PartSheet("trip-$id", id, isWindow = true) { TripFormScreen(form, state, actions.trips) {} }

    @Test
    fun lookAndWorkAsDecided() {
        val old = Contact.NotUpToDate(LastContact.At(now.minusSeconds(3_600)))
        val changed = trips[1].copy(details = poo.copy(stool = Stool.LOOSE), updatedAt = now, updatedBy = "bo")
        assertLookAndWorkAsDecided(
            listOf(
                today("sheet", ready(trips), form().copy(isPage = false)),
                list("list", ready(trips)),
                list("none", ready(emptyList())),
                list("unread", Samples.ready(ada, today) { copy(events = ShownEvents(isRead = false)) }),
                list("offline", ready(trips.drop(1)).copy(contact = old)),
                list("ahead", ready(trips + Samples.trip("ahead", now.plusSeconds(7_200)))),
                page("new", form()),
                page("changed", form(trips[1]), ready(trips.map { if (it.id == changed.id) changed else it })),
                page("waits", form(trips[1]), state = null),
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
