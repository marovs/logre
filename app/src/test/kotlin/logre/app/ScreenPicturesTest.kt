package logre.app

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.flowOf
import logre.app.data.LogKeeper
import logre.app.data.Member
import logre.app.data.NewInvite
import logre.app.data.Session
import logre.app.data.Unsaved
import logre.app.household.HouseholdActions
import logre.app.household.HouseholdContent
import logre.app.household.HouseholdState
import logre.app.household.Removal
import logre.app.start.ChooseScreen
import logre.app.start.FoundScreen
import logre.app.start.JoinScreen
import logre.app.start.JoinedScreen
import logre.app.ui.PartSheet
import logre.app.ui.PhoneSetup
import logre.app.ui.Pictures
import logre.app.ui.StartLoading
import logre.domain.household.InviteCode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import java.lang.reflect.Proxy
import java.time.Instant
import java.time.ZoneOffset

/** Every screen in its main states, with made-up people and dogs. */
@RunWith(ParameterizedRobolectricTestRunner::class)
internal class ScreenPicturesTest(
    setup: PhoneSetup,
) : Pictures(setup) {
    override val withFields = setOf("start-found", "start-join")

    private val joined = Instant.parse("2026-12-28T12:00:00Z")
    private val household =
        HouseholdState.Ready(
            session = Session("ann", "home", ZoneOffset.UTC),
            me = Member("ann", "Ann", true, joined),
            others = listOf(Member("bo", "Bo", true, joined)),
            removed = listOf(Member("cat", "Cat", false, joined)),
            invite = null,
            joined = null,
            sent = true,
            current = true,
            incomplete = false,
        )
    private val invite = NewInvite(checkNotNull(InviteCode.from("ABCD-EFGH-2345")), joined.plusSeconds(3_600))

    @Suppress("UNCHECKED_CAST")
    private inline fun <reified T> nothing() =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, _, _ -> null } as T

    private fun sheet(
        id: String,
        content: @Composable () -> Unit,
    ) = PartSheet(id, id, isWindow = true, content)

    private val nothingLost =
        object : LogKeeper {
            override fun observe() = flowOf(Unsaved())

            override fun tryAgain(id: String) = Unit

            override fun forget(id: String) = Unit
        }

    private fun household(
        id: String,
        state: HouseholdState,
        problem: Int? = null,
        removal: Removal? = null,
    ) = sheet("household-$id") {
        val bar = @Composable { PartBar(Part.HOUSEHOLD, "Ada") {} }
        Frame(nothingLost, bar.takeIf { state is HouseholdState.Ready }) {
            HouseholdContent(state, problem, isWorking = false, removal, nothing<HouseholdActions>(), {})
        }
    }

    @Test
    fun lookAndWorkAsDecided() =
        assertLookAndWorkAsDecided(
            listOf(
                sheet("start-choose") { ChooseScreen {} },
                sheet("start-found") { FoundScreen("Ann", R.string.cannot_start_problem, false, {}, {}) },
                sheet("start-join") { JoinScreen("Bo", R.string.join_wrong_code, false, { _, _ -> }, {}) },
                sheet("start-joined") { JoinedScreen {} },
                sheet("start-loading") { StartLoading(lasts = true) },
                household("people", household),
                household("invite", household.copy(invite = invite)),
                household("offline", household.copy(sent = false, current = false, incomplete = true)),
                household("removing", household, removal = Removal("bo", "Bo", replacesPhone = false)),
                household("lost", HouseholdState.AccessLost),
            ),
        )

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
