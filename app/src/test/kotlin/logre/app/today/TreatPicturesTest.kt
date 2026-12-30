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
import logre.domain.dog.Setting
import logre.domain.dog.TreatShare
import logre.domain.event.Event
import logre.domain.event.EventToLog
import logre.domain.event.Treat
import logre.domain.event.TreatFood
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(ParameterizedRobolectricTestRunner::class)
internal class TreatPicturesTest(
    setup: PhoneSetup,
) : Pictures(setup) {
    override val withFields = setOf("treat-new", "treat-food", "treat-changed", "treat-waits")

    private val today = LocalDate.of(2026, 12, 28)
    private val ada = Samples.puppy(today, ZoneOffset.UTC, "Ada")
    private val now = Instant.parse("2026-12-28T14:00:00Z")
    private val share = Setting("share", TreatShare(10), now, now)
    private val setAside = ada.copy(settings = ada.settings + share)
    private val some = Treat("Dry test", 19, TreatFood("dry", 5))
    private val treats =
        listOf(
            Samples.treat("chew", now.minusSeconds(130 * 60), Treat("Chew", 25), by = "bo", note = "At the vet"),
            Samples.treat("some", now.minusSeconds(290 * 60), some),
            Samples.treat("undone", now.minusSeconds(400 * 60), deletedAt = now.minusSeconds(60)),
        )
    private val actions = recordingActions { }

    private fun ready(treats: List<Event>) =
        Samples.ready(setAside, today) { copy(events = ShownEvents(treats).at(this@TreatPicturesTest.now)) }

    private fun form(before: Event? = null) =
        EventForm(
            ready(treats).session,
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
    ) = PartSheet("treat-$id", id, isWindow = true) {
        Frame(nothingLost, { PartBar(Part.TODAY, "Ada") {} }) {
            TodayContent(PageState.Ready(state), false, actions, {}, {}, {}, treat = form)
        }
    }

    private fun list(
        id: String,
        state: TodayPage,
    ) = PartSheet("treat-$id", id) {
        Column(Modifier.padding(LogreTheme.spacing.l), Arrangement.spacedBy(LogreTheme.spacing.m)) {
            val shown = checkNotNull(state.shown)
            TripLog(state, shown, actions)
            TreatLog(state, shown, actions)
        }
    }

    private fun page(
        id: String,
        form: EventForm,
        state: TodayPage? = ready(treats),
    ) = PartSheet("treat-$id", id, isWindow = true) { TreatFormScreen(form, state, actions.treats) {} }

    @Test
    fun lookAndWorkAsDecided() {
        val old = Contact.NotUpToDate(LastContact.At(now.minusSeconds(3_600)))
        val more = treats + Samples.treat("more", now.minusSeconds(60), Treat("Bone", 60))
        val changed = treats[0].copy(details = Treat("Biscuit", 12), updatedAt = now, updatedBy = "bo")
        assertLookAndWorkAsDecided(
            listOf(
                today("sheet", ready(treats), form().copy(isPage = false)),
                list("list", ready(treats)),
                list("none", Samples.ready(ada, today)),
                list("more", ready(more)),
                list("offline", ready(treats).copy(contact = old)),
                list("ahead", ready(treats + Samples.treat("ahead", now.plusSeconds(7_200)))),
                page("new", form()),
                page("food", form(treats[1])),
                page("changed", form(treats[0]), ready(listOf(changed) + treats.drop(1))),
                page("waits", form(treats[0]), state = null),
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
