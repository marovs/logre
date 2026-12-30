package logre.app.household

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import logre.app.R
import logre.app.data.Member
import logre.app.data.NewInvite
import logre.app.data.Session
import logre.app.ui.LogreTheme
import logre.domain.contact.Contact
import logre.domain.contact.PageState
import logre.domain.household.InviteCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class HouseholdContentTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val now = Instant.parse("2026-12-28T12:00:00Z")
    private val ann = Member("ann", "Ann", true, now)
    private val bo = Member("bo", "Bo", true, now)
    private val invite = NewInvite(InviteCode.new(), now.plusSeconds(3_600))
    private val ready =
        HouseholdPage(
            session = Session("ann", "home", ZoneOffset.UTC),
            me = ann,
            others = listOf(bo),
            removed = emptyList(),
            invite = null,
            joined = null,
            sent = true,
            contact = Contact.UpToDate,
            today = LocalDate.of(2026, 12, 28),
            incomplete = false,
        )
    private val calls = mutableListOf<String>()

    private val actions =
        object : HouseholdActions {
            override fun tryAgain() = record("again")

            override fun rename(name: String) = record("rename $name")

            override fun makeInvite() = record("invite")

            override fun closeInvite() = record("hide")

            override fun ask(
                member: Member,
                replacesPhone: Boolean,
            ) = record("ask ${member.uid} $replacesPhone")

            override fun answer(isSure: Boolean) = record("answer $isSure")

            private fun record(call: String) {
                calls += call
            }
        }

    private var state: HouseholdPage by mutableStateOf(ready)
    private var failure: PageState<Nothing>? by mutableStateOf(null)
    private var isWorking by mutableStateOf(false)
    private var removal by mutableStateOf<Removal?>(null)
    private val screen by lazy { StateRestorationTester(compose) }

    @Before
    fun setUp() =
        screen.setContent {
            LogreTheme {
                HouseholdContent(failure ?: PageState.Ready(state), null, isWorking, removal, actions, onJoin = {
                    calls +=
                        "join"
                })
            }
        }

    private fun text(
        @StringRes id: Int,
        vararg arguments: Any,
    ) = context.getString(id, *arguments)

    private fun tap(
        @StringRes id: Int,
    ) = compose.onNodeWithText(text(id)).performScrollTo().performClick()

    private fun assertShown(
        text: String,
        count: Int = 1,
    ) = compose.onAllNodesWithText(text).assertCountEquals(count)

    @Test
    fun onlyOthersCanBeRemovedOrReplaced() {
        compose.onNodeWithText(text(R.string.name_and_me, "Ann")).performClick()
        assertNobodyCanBeRemoved()
        compose.onNodeWithText(text(R.string.cancel)).performClick()
        openBo()
        choose(R.string.remove_member)
        assertNobodyCanBeRemoved()
        openBo()
        choose(R.string.replace_phone)
        assertEquals(listOf("ask bo false", "ask bo true"), calls)
    }

    private fun assertNobodyCanBeRemoved() {
        assertShown(text(R.string.remove_member), 0)
        assertShown(text(R.string.replace_phone), 0)
    }

    private fun openBo() = compose.onNodeWithText("Bo").performScrollTo().performClick()

    private fun choose(
        @StringRes id: Int,
    ) = compose.onNodeWithText(text(id)).performClick()

    @Test
    fun theChoicesForSomeoneCloseWhenTheyHaveBeenRemovedMeanwhile() {
        openBo()
        assertShown(text(R.string.remove_member))
        screen.emulateSavedInstanceStateRestore()
        assertShown(text(R.string.remove_member))
        state = ready.copy(others = emptyList())
        assertNobodyCanBeRemoved()
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun removingAsksFirstAndNoticesThatSomeoneElseDidIt() {
        removal = Removal("bo", "Bo", replacesPhone = false)
        assertShown(text(R.string.remove_help, "Bo"))
        compose.onNodeWithText(text(R.string.cancel)).performClick()
        assertEquals(listOf("answer false"), calls)
        state = ready.copy(others = emptyList(), removed = listOf(bo.copy(isActive = false)))
        assertShown(text(R.string.already_removed, "Bo"))
        assertShown(text(R.string.remove_member), 0)
    }

    @Test
    fun theCodeIsShownAsTextAndQrCodeAndCopiedOnlyWhenAskedTo() {
        assertShown(invite.code.grouped, 0)
        state = ready.copy(invite = invite)
        assertShown(invite.code.grouped)
        compose.onNodeWithContentDescription(text(R.string.qr_code)).performScrollTo()
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.clearPrimaryClip()
        compose.waitForIdle()
        assertFalse(clipboard.hasPrimaryClip())
        tap(R.string.copy_code)
        compose.runOnIdle {
            val clip = checkNotNull(clipboard.primaryClip)
            assertEquals(invite.code.grouped, clip.getItemAt(0).text)
            assertTrue(clip.description.extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
            clipboard.clearPrimaryClip()
        }
        tap(R.string.hide_code)
        assertEquals(listOf("hide"), calls)
    }

    @Test
    fun aNewNameIsStillThereAfterAndroidHasEndedTheApp() {
        compose.onNodeWithText(text(R.string.name_and_me, "Ann")).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("Anna")
        screen.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(text(R.string.save)).performClick()
        assertEquals(listOf("rename Anna"), calls)
    }

    @Test
    fun anEmptyNameCanNotBeSaved() {
        compose.onNodeWithText(text(R.string.name_and_me, "Ann")).performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement(" ")
        assertShown(text(R.string.name_problem))
        compose.onNodeWithText(text(R.string.save)).assertIsNotEnabled()
    }

    @Test
    fun aListThatMayLackSomeoneSaysSo() {
        assertShown(text(R.string.household_incomplete), 0)
        state = ready.copy(incomplete = true)
        assertShown(text(R.string.household_incomplete))
    }

    @Test
    fun aPhoneInTheWrongHouseholdIsToldWhatToDo() {
        tap(R.string.wrong_household)
        assertShown(text(R.string.wrong_household_help))
        choose(R.string.close)
        state = ready.copy(invite = invite)
        assertShown(text(R.string.invite_has_household))
    }

    @Test
    fun onlyOneThingHappensAtATime() {
        isWorking = true
        for (button in listOf(text(R.string.name_and_me, "Ann"), "Bo", text(R.string.make_invite))) {
            compose.onNodeWithText(button).performScrollTo().assertIsNotEnabled()
        }
        isWorking = false
        openBo()
        isWorking = true
        for (row in listOf(R.string.remove_member, R.string.replace_phone)) {
            compose.onNodeWithText(text(row)).assertIsNotEnabled()
        }
    }

    @Test
    fun lostAccessAndAFullPhoneAreNotTheSame() {
        failure = PageState.AccessLost
        assertShown(text(R.string.access_lost))
        tap(R.string.have_invite)
        assertEquals(listOf("join"), calls)
        assertShown(text(R.string.access_lost_alone))
        failure = PageState.NoStorage
        assertShown(text(R.string.access_lost), 0)
        assertShown(text(R.string.no_storage))
        tap(R.string.try_again)
        assertEquals(listOf("join", "again"), calls)
    }
}
