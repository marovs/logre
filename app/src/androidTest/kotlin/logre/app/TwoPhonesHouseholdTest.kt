package logre.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import logre.domain.MealKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds

/** Ann founds a household and Bo joins it, each on their own phone. */
@RunWith(AndroidJUnit4::class)
class TwoPhonesHouseholdTest {
    @get:Rule
    val phones = Phones()

    private val clock = Clock.systemUTC()
    private val dinner = MealKey(LocalDate.now(clock), "dinner")
    private lateinit var ann: Phone
    private lateinit var bo: Phone
    private lateinit var annSession: Session
    private lateinit var boSession: Session
    private lateinit var boSessions: FirestoreSessions

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60.seconds, block) }

    private fun Phone.members() = FirestoreMemberRepository(firestore, clock)

    private fun Phone.meals() = FirestoreMealRepository(firestore, clock)

    @Before
    fun setUp() =
        test {
            ann = phones.start()
            bo = phones.start()
            annSession = FirestoreSessions(ann.auth, ann.firestore, newSettings(), clock).found("Ann")
            boSessions = FirestoreSessions(bo.auth, bo.firestore, newSettings(), clock)
            boSession = boSessions.join(ann.members().invite(annSession).code, "Bo")
        }

    private suspend fun Phone.log(session: Session) =
        meals().log(session, "dog", dinner, Samples.given(session.uid, 60, clock))

    private suspend fun Phone.whoLogged(session: Session): List<String> {
        val names =
            members()
                .observe(session)
                .first { it.current }
                .value
                .associate { it.uid to it.name }
        val meals =
            meals()
                .observe(
                    session,
                    "dog",
                    dinner.date,
                ).first { it.current && it.sent && it.value.isNotEmpty() }
        return meals.value
            .single()
            .entries
            .map { names.getValue(it.by) }
            .sorted()
    }

    private suspend fun Phone.hasAccess(session: Session) =
        runCatching { meals().observe(session, "dog", dinner.date).first { it.current } }
            .onFailure { assertTrue("$it", it is AccessLostException) }
            .isSuccess

    @Test
    fun bothSeeEachOthersMealsUntilOneIsRemovedAndTheNameStaysInTheHistory() =
        test {
            ann.log(annSession)
            bo.log(boSession)
            for ((phone, session) in listOf(ann to annSession, bo to boSession)) {
                assertEquals(listOf("Ann", "Bo"), phone.whoLogged(session))
            }
            ann.members().remove(annSession, bo.uid)
            assertEquals(false, bo.hasAccess(boSession))
            assertTrue(runCatching { bo.log(boSession) }.exceptionOrNull() is RefusedException)
            assertEquals(listOf("Ann", "Bo"), ann.whoLogged(annSession))
            val removed =
                ann
                    .members()
                    .observe(annSession)
                    .first { it.current }
                    .value
                    .single { it.uid == bo.uid }
            assertEquals(false, removed.isActive)

            boSessions.join(ann.members().invite(annSession).code, "Bo")
            assertEquals(true, bo.hasAccess(boSession))
            assertEquals(listOf("Ann", "Bo"), bo.whoLogged(boSession))
        }

    @Test
    fun aPhoneThatIsOpenLearnsThatItWasRemoved() =
        test {
            val lost =
                async(Dispatchers.IO) {
                    runCatching {
                        bo.members().observe(boSession).first { read ->
                            read.value.none { it.uid == bo.uid }
                        }
                    }
                }
            bo.members().observe(boSession).first { it.current }
            ann.members().remove(annSession, bo.uid)
            assertTrue(lost.await().exceptionOrNull() is AccessLostException)
        }

    @Test
    fun aPhoneIsReplacedInOneStep() =
        test {
            val invite = ann.members().invite(annSession, replacing = bo.uid)
            assertEquals(false, bo.hasAccess(boSession))
            val new = phones.start()
            val session = FirestoreSessions(new.auth, new.firestore, newSettings(), clock).join(invite.code, "Bo")
            assertEquals(true, new.hasAccess(session))
            val again = ann.members().invite(annSession, replacing = bo.uid)
            assertTrue(again.code != invite.code)
        }

    @Test
    fun whenBothRemoveEachOtherOneIsLeft() =
        test {
            val results =
                listOf(
                    async(Dispatchers.IO) { runCatching { ann.members().remove(annSession, bo.uid) } },
                    async(Dispatchers.IO) { runCatching { bo.members().remove(boSession, ann.uid) } },
                ).awaitAll()
            assertEquals(1, results.count { it.isSuccess })
            assertTrue(results.single { it.isFailure }.exceptionOrNull() is RefusedException)
            assertEquals(1, listOf(ann.hasAccess(annSession), bo.hasAccess(boSession)).count { it })
        }

    @Test
    fun removingTwiceIsFineAndRemovingYourselfIsRefused() =
        test {
            repeat(2) { ann.members().remove(annSession, bo.uid) }
            assertTrue(runCatching { ann.members().remove(annSession, ann.uid) }.exceptionOrNull() is RefusedException)
            assertEquals(true, ann.hasAccess(annSession))
        }

    @Test
    fun aNewNameReachesTheOtherPhoneAndEarlierLogs() =
        test {
            bo.log(boSession)
            bo.members().observe(boSession).first { it.current }
            bo.firestore.disableNetwork().await()
            val renaming = async { bo.members().rename(boSession, "Bobby") }
            assertEquals(
                "Bobby",
                bo
                    .members()
                    .observe(boSession)
                    .first { !it.sent }
                    .value
                    .single { it.uid == bo.uid }
                    .name,
            )
            bo.firestore.enableNetwork().await()
            renaming.await()
            assertEquals(listOf("Bobby"), ann.whoLogged(annSession))
        }

    @Test
    fun withoutAConnectionNobodyIsRemovedOrInvitedLater() =
        test {
            val offline = phones.create(firestorePort = deadPort())
            val session =
                annSession.copy(
                    uid =
                        offline.auth
                            .signInAnonymously()
                            .await()
                            .user!!
                            .uid,
                )
            val results =
                listOf(
                    async(Dispatchers.IO) { runCatching { offline.members().remove(session, bo.uid) } },
                    async(Dispatchers.IO) { runCatching { offline.members().invite(session) }.map { } },
                ).awaitAll()
            for (result in results) assertTrue("$result", result.exceptionOrNull() is NoConnectionException)
            val member = ann.firestore.document("households/${annSession.householdId}/members/${bo.uid}")
            assertEquals("active", member.get(Source.SERVER).await().getString("status"))
        }
}
