package logre.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import logre.domain.Meal
import logre.domain.MealKey
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class)
class TodayViewModelTest {
    private val session = Session("ann", "home", "dog", ZoneId.of("Europe/Oslo"))
    private var now = Instant.parse("2026-12-28T17:00:00Z")
    private var openFails: Exception? = null
    private var observeFails: Exception? = null
    private var logFails: Exception? = null
    private val logged = mutableListOf<MealKey>()

    private val sessions =
        object : Sessions {
            override suspend fun open() = openFails?.let { throw it } ?: session
        }
    private val meals =
        object : MealRepository {
            override fun observe(
                session: Session,
                key: MealKey,
            ): Flow<ObservedMeal> =
                observeFails?.let { flow { throw it } } ?: flowOf(ObservedMeal(Meal(key), sent = true, current = true))

            override suspend fun logGiven(
                session: Session,
                key: MealKey,
            ) {
                logFails?.let { throw it }
                logged += key
            }
        }
    private val clock =
        object : Clock() {
            override fun instant() = now

            override fun getZone() = ZoneOffset.UTC

            override fun withZone(zone: ZoneId) = this
        }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open() =
        TodayViewModel(sessions, meals, clock).also { viewModel ->
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
        }

    private fun TodayViewModel.ready() = assertIs<TodayState.Ready>(state.value)

    @Test
    fun `trying again works once the connection is back`() =
        runTest {
            openFails = NoConnectionException()
            val viewModel = open()
            assertEquals(TodayState.CannotStart, viewModel.state.value)
            openFails = null
            viewModel.tryAgain()
            runCurrent()
            viewModel.ready()
        }

    @Test
    fun `a phone without access is told so`() =
        runTest {
            openFails = AccessLostException()
            assertEquals(TodayState.AccessLost, open().state.value)
            openFails = null
            observeFails = AccessLostException()
            assertEquals(TodayState.AccessLost, open().state.value)
        }

    @Test
    fun `a refused log is shown until the next one is accepted`() =
        runTest {
            val viewModel = open()
            logFails = RefusedException()
            viewModel.given(viewModel.ready())
            runCurrent()
            assertTrue(viewModel.refused.value)
            logFails = null
            viewModel.given(viewModel.ready())
            runCurrent()
            assertFalse(viewModel.refused.value)
        }

    @Test
    fun `an open screen moves to the next day, but a tap logs the meal it was shown`() =
        runTest {
            val viewModel = open()
            val yesterday = viewModel.ready()
            now = Instant.parse("2026-12-28T23:00:00Z")
            advanceTimeBy(1.minutes)
            assertEquals(
                LocalDate.of(2026, 12, 29),
                viewModel
                    .ready()
                    .dinner.key.date,
            )
            viewModel.given(yesterday)
            runCurrent()
            assertEquals(listOf(yesterday.dinner.key), logged)
        }
}
