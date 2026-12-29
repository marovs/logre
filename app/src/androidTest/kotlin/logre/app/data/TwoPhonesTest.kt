package logre.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED
import com.google.firebase.firestore.Source
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import logre.app.Admin
import logre.app.Phone
import logre.app.Phones
import logre.app.Samples
import logre.app.newSettings
import logre.domain.meal.Meal
import logre.domain.meal.MealKey
import logre.domain.meal.MealStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class TwoPhonesTest {
    @get:Rule
    val phones = Phones()

    private val clock = AppClock()
    private val dinner = MealKey(LocalDate.now(clock), "dinner")

    private suspend fun foundHousehold(phone: Phone) =
        FirestoreSessions(phone.auth, phone.firestore, newSettings(), clock).found("Test")

    private suspend fun Phone.log(
        session: Session,
        grams: Int = 60,
    ) = meals().log(session, "dog", dinner, Samples.given(session.uid, grams, clock.instant()))

    private fun Phone.dinners(session: Session) =
        meals().observe(session, "dog", dinner.date).map { read ->
            ObservedMeal(read.value.find { it.key == dinner } ?: Meal(dinner), read.sent, read.current)
        }

    private data class ObservedMeal(
        val meal: Meal,
        val sent: Boolean,
        val current: Boolean,
    )

    private fun test(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) =
        runBlocking { withTimeout(60.seconds, block) }

    @Test
    fun bothEntriesSurviveWhenTwoPhonesLogTheSameMealOffline() =
        test {
            val ann = phones.start()
            val bo = phones.start()
            val annSession = foundHousehold(ann)
            Admin.setMember(annSession.householdId, bo.uid, "active")
            val boSession = annSession.copy(uid = bo.uid)

            ann.firestore.disableNetwork().await()
            bo.firestore.disableNetwork().await()
            val annLog = async { ann.log(annSession) }
            val boLog = async { bo.log(boSession) }
            val offline = ann.dinners(annSession).first { it.meal.status != MealStatus.NotLogged }
            assertFalse(offline.sent)

            ann.firestore.enableNetwork().await()
            bo.firestore.enableNetwork().await()
            annLog.await()
            boLog.await()

            for ((phone, session) in listOf(ann to annSession, bo to boSession)) {
                val seen =
                    phone.dinners(session).first {
                        it.sent && it.current && it.meal.status is MealStatus.LoggedBySeveral
                    }
                assertEquals(
                    setOf(ann.uid, bo.uid),
                    seen.meal.entries
                        .map { it.by }
                        .toSet(),
                )
            }
        }

    @Test
    fun anOfflinePhoneKnowsThatItMayMissOthersLogs() =
        test {
            val ann = phones.start()
            val bo = phones.start()
            val annSession = foundHousehold(ann)
            Admin.setMember(annSession.householdId, bo.uid, "active")
            ann.firestore.disableNetwork().await()
            bo.log(annSession.copy(uid = bo.uid))

            val offline = ann.dinners(annSession).first()
            assertEquals(MealStatus.NotLogged, offline.meal.status)
            assertFalse(offline.current)

            ann.firestore.enableNetwork().await()
            val online = ann.dinners(annSession).first { it.current }
            assertTrue(online.meal.status is MealStatus.Logged)
        }

    @Test
    fun loggingAgainReplacesOnlyYourOwnEntry() =
        test {
            val ann = phones.start()
            val bo = phones.start()
            val annSession = foundHousehold(ann)
            Admin.setMember(annSession.householdId, bo.uid, "active")
            bo.log(annSession.copy(uid = bo.uid))
            ann.log(annSession)

            val path = "households/${annSession.householdId}/dogs/dog/meals/${dinner.id}"
            val meal = ann.firestore.document(path)
            meal.update("entries.${ann.uid}.note", "old note").await()
            ann.log(annSession)

            val saved = meal.get(Source.SERVER).await()
            assertFalse(saved.contains("entries.${ann.uid}.note"))
            assertTrue(saved.contains("entries.${ann.uid}.at"))
            assertTrue(saved.contains("entries.${bo.uid}.at"))
        }

    /** Why the app must read a log back before calling it saved. See docs/data-model.md. */
    @Test
    fun aRefusedOfflineLogDisappearsAlthoughPendingWritesReportSuccess() =
        test {
            val ann = phones.start()
            val bo = phones.start()
            val annSession = foundHousehold(ann)
            Admin.setMember(annSession.householdId, bo.uid, "active")
            val boSession = annSession.copy(uid = bo.uid)

            bo.firestore.disableNetwork().await()
            val log = async { runCatching { bo.log(boSession) } }
            bo.dinners(boSession).first { it.meal.status is MealStatus.Logged }
            Admin.setMember(annSession.householdId, bo.uid, "removed")
            bo.firestore.enableNetwork().await()

            bo.firestore.waitForPendingWrites().await()
            val error = log.await().exceptionOrNull()
            assertTrue(error is RefusedException)
            assertEquals(PERMISSION_DENIED, (error?.cause as? FirebaseFirestoreException)?.code)
            val seenByAnn = ann.dinners(annSession).first { it.current }
            assertEquals(MealStatus.NotLogged, seenByAnn.meal.status)
        }
}
