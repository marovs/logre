package logre.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import logre.app.Admin
import logre.app.Phone
import logre.app.Phones
import logre.app.Samples
import logre.app.newSettings
import logre.domain.dog.BodyCheck
import logre.domain.dog.Dog
import logre.domain.food.DayPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.temporal.ChronoUnit
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class TwoPhonesBodyCheckTest {
    @get:Rule
    val phones = Phones()

    private val clock = AppClock()
    private val now = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    private class Person(
        val phone: Phone,
        val session: Session,
    ) {
        val checks = phone.bodyChecks()

        suspend fun seen(until: (Observed<List<BodyCheck>?>) -> Boolean) = checks.observe(session, "Test").first(until)

        suspend fun plan(dog: Dog): DayPlan {
            val read = phone.dogs().observeRecord(session, dog)
            val record = read.first { it.sent && it.current && it.value.foods.size == 2 }.value
            return record.plan(
                record.dog.createdAt
                    .atZone(session.timeZone)
                    .toLocalDate()
                    .plusWeeks(1),
            )
        }
    }

    private fun test(block: suspend CoroutineScope.(ann: Person, bo: Person) -> Unit) =
        runBlocking {
            withTimeout(60.seconds) {
                val ann = phones.start()
                val bo = phones.start()
                val session = FirestoreSessions(ann.auth, ann.firestore, newSettings(), AppClock()).found("Test")
                Admin.setMember(session.householdId, bo.uid, "active")
                block(Person(ann, session), Person(bo, session.copy(uid = bo.uid)))
            }
        }

    @Test
    fun aBodyCheckReachesTheOtherPhoneAndNeverChangesTheFood() =
        test { ann, bo ->
            val puppy = Samples.puppy(clock.today(ann.session), ann.session.timeZone)
            ann.phone.store(ann.session, puppy)
            val before = bo.plan(puppy.dog)
            assertTrue(before is DayPlan.Calculated)

            ann.phone.firestore
                .disableNetwork()
                .await()
            val check = BodyCheck("check", 9, now, note = "After a bath", createdAt = now)
            val add = async { ann.checks.add(ann.session, "Test", check) }
            val offline = ann.seen { !it.value.isNullOrEmpty() }
            assertEquals(false to false, offline.sent to offline.current)
            ann.phone.firestore
                .enableNetwork()
                .await()
            add.await()

            val seen = checkNotNull(bo.seen { it.current && !it.value.isNullOrEmpty() }.value).single()
            assertEquals(
                check.copy(createdAt = seen.createdAt, changedAt = seen.changedAt, changedBy = ann.session.uid),
                seen,
            )
            assertEquals(before, bo.plan(puppy.dog))

            bo.checks.setDeleted(bo.session, "Test", seen, deleted = true)
            val deleted = checkNotNull(ann.seen { it.current && it.value?.single()?.deleted == true }.value).single()
            assertEquals(bo.session.uid, deleted.changedBy)
            ann.checks.setDeleted(ann.session, "Test", deleted, deleted = false)
            val restored = checkNotNull(bo.seen { it.current && it.value?.single()?.deleted == false }.value).single()
            assertEquals(9 to "After a bath", restored.score to restored.note)
            assertEquals(before, ann.plan(puppy.dog))
        }

    @Test
    fun aPhoneThatIsNoLongerInTheHouseholdIsNeverToldThatThereAreNoChecks() =
        test { ann, bo ->
            ann.checks.add(ann.session, "Test", BodyCheck("check", 4, now, createdAt = now))
            Admin.setMember(ann.session.householdId, bo.session.uid, "removed")
            val read = bo.seen { it.incomplete }
            assertNull(read.value)
        }
}
