package logre.app.dog

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.R
import logre.app.Samples
import logre.app.data.Session
import logre.app.ui.LogreTheme
import logre.app.ui.day
import logre.domain.contact.Contact
import logre.domain.contact.PageState
import logre.domain.dog.Activity
import logre.domain.dog.BODY_SCORES
import logre.domain.dog.BodyCheck
import logre.domain.dog.BodyCheckDraft
import logre.domain.dog.LifeStage
import logre.domain.dog.Setting
import logre.domain.dog.sorted
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class BodyContentTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate.of(2026, 12, 28)
    private val now = Instant.parse("2026-12-28T12:00:00Z")
    private val session = Session("ann", "home", ZoneOffset.UTC)
    private val ada = Samples.puppy(today, ZoneOffset.UTC, "Ada")
    private val calls = mutableListOf<String>()
    private val drafts = mutableListOf<BodyCheckDraft>()
    private val check = BodyCheck("a", 6, now, "After a bath", createdAt = now)

    private val actions =
        object : BodyActions {
            override fun tryAgain() {
                calls += "again"
            }

            override fun open(dogId: String) {
                calls += "open $dogId"
            }

            override fun setDeleted(
                dogId: String,
                check: BodyCheck,
                deleted: Boolean,
            ) {
                calls += "deleted $dogId ${check.id} $deleted"
            }
        }

    private fun ready(vararg checks: BodyCheck) =
        BodyPage(session, ada, checks.toList().sorted(now), today, sent = true, contact = Contact.UpToDate)

    private var state: BodyPage by mutableStateOf(ready(check))
    private var opensLinks = true

    private fun show() =
        compose.setContent {
            val links =
                object : UriHandler {
                    override fun openUri(uri: String) {
                        require(opensLinks)
                        calls += uri
                    }
                }
            CompositionLocalProvider(LocalUriHandler provides links) {
                LogreTheme { BodyContent(PageState.Ready(state), actions, {}, {}) }
            }
        }

    private fun showForm() =
        compose.setContent {
            LogreTheme { BodyFormScreen(BodyForm(session, "Ada", today, "id"), ada, today, { drafts += it }, {}, {}) }
        }

    private fun text(
        @StringRes id: Int,
        vararg arguments: Any,
    ) = ApplicationProvider.getApplicationContext<Context>().getString(id, *arguments)

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    private fun assertSaid(
        text: String,
        count: Int = 1,
    ) = compose.onAllNodes(hasText(text)).assertCountEquals(count)

    private val row get() = text(R.string.label_and_value, day(today), text(R.string.body_score, 6))

    @Test
    fun theLatestScoreStandsWithWhatItMeansAndHowTheDogGrows() {
        show()
        assertSaid(text(R.string.body_score, 6))
        assertSaid(text(R.string.body_6))
        assertSaid(text(R.string.weight_and_growth))
        assertSaid(text(R.string.body_scale_puppy))
        assertSaid(text(R.string.body_changes_nothing, "Ada"))
        val adult = Setting("adult", LifeStage.Adult(8_000, Activity.LOW), now, now)
        state = ready(check).copy(record = ada.copy(settings = ada.settings + adult))
        assertSaid(text(R.string.body_scale_puppy), 0)
        assertSaid(text(R.string.body_changes_nothing, "Ada"))
    }

    @Test
    fun nothingFoundIsOnlyCertainFromTheServer() {
        state = ready()
        show()
        assertSaid(text(R.string.no_body_checks))
        state = ready().copy(contact = Samples.outOfDate)
        assertSaid(text(R.string.no_body_checks), 0)
        assertSaid(text(R.string.body_checks_not_here))
        state = ready().copy(incomplete = true)
        assertSaid(text(R.string.no_body_checks), 0)
        assertSaid(text(R.string.body_checks_incomplete))
        state = ready().copy(checks = null, incomplete = true)
        assertSaid(text(R.string.no_body_checks), 0)
        assertSaid(text(R.string.body_checks_unreadable))
        assertSaid(text(R.string.check_body), 0)
    }

    @Test
    fun onlyTheChecksAreMissingWhenTheyCannotBeRead() {
        state = ready().copy(checks = null, incomplete = true)
        show()
        assertSaid(text(R.string.body_checks_unreadable))
        assertSaid(text(R.string.no_body_checks), 0)
        assertSaid(text(R.string.body_checks_not_here), 0)
        assertSaid(text(R.string.weight_and_growth))
        assertSaid(text(R.string.body_changes_nothing, "Ada"))
        tap(text(R.string.try_again))
        assertEquals(listOf("again"), calls)
    }

    @Test
    fun oneIsDeletedFromItsRowAndRestoredWhereItStood() {
        show()
        tap(row)
        assertSaid(text(R.string.body_6), 2)
        compose.onNodeWithText(text(R.string.delete)).performClick()
        assertSaid(text(R.string.delete), 0)
        assertEquals(listOf("deleted Ada a true"), calls)
        calls.clear()
        state = ready(check.copy(deleted = true))
        assertSaid(text(R.string.no_body_checks))
        tap(text(R.string.restore))
        assertEquals(listOf("deleted Ada a false"), calls)
    }

    @Test
    fun theScaleCanBeReadAtFediafAndAPhoneThatCannotOpenItSaysWhere() {
        val address = text(R.string.fediaf_link)
        show()
        tap(text(R.string.read_at_fediaf))
        assertEquals(listOf(address), calls)
        opensLinks = false
        tap(text(R.string.read_at_fediaf))
        assertSaid(text(R.string.cannot_open_link, address))
    }

    @Test
    fun aScoreIsChosenAmongAllNineAndSavedWithItsNote() {
        showForm()
        for (score in BODY_SCORES) {
            tap(text(R.string.body_score, score))
            compose.onNodeWithText(text(R.string.body_score, score)).assertIsSelected()
        }
        tap(text(R.string.body_score, 4))
        compose
            .onNode(hasSetTextAction() and hasText(text(R.string.note)))
            .performScrollTo()
            .performTextReplacement("Test")
        compose.onNodeWithText(text(R.string.save)).performClick()
        assertEquals(listOf(BodyCheckDraft(4, today, "Test")), drafts)
    }
}
