package logre.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import logre.app.Admin
import logre.app.FullDisk
import logre.app.Phone
import logre.app.Phones
import logre.app.deadPort
import logre.app.newSettings
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.seconds

/** Ann's phone is updated to version 1, which changes the food. Bo's still has version 0. */
@RunWith(AndroidJUnit4::class)
class HouseholdVersionsTest {
    @get:Rule
    val phones = Phones()

    private val clock = AppClock()
    private val annSettings = newSettings()
    private val boSettings = newSettings()
    private lateinit var ann: Phone
    private lateinit var bo: Phone
    private lateinit var annSession: Session
    private lateinit var boSession: Session
    private lateinit var boSessions: FirestoreSessions

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60.seconds, block) }

    private fun Phone.versions(
        settings: DataStore<Preferences>,
        version: Long,
    ) = HouseholdVersions(firestore, settings, clock, version, sameFoodSince = version)

    private suspend fun HouseholdVersions.waitUntilTooOld(session: Session) =
        assertEquals(true, isTooOld(session).first { it })

    @Before
    fun setUp() =
        test {
            ann = phones.start()
            bo = phones.start()
            annSession = FirestoreSessions(ann.auth, ann.firestore, newSettings(), clock).found("Ann")
            val code = FirestoreMemberRepository(ann.firestore, clock).invite(annSession).code
            boSessions = FirestoreSessions(bo.auth, bo.firestore, newSettings(), clock)
            boSession = boSessions.join(code, "Bo")
            Admin.setMinAppVersion(annSession.householdId, 0)
        }

    @Test
    fun anUpdatedPhoneMakesTheOtherOneAskForAnUpdateAlsoWithoutAConnection() =
        test {
            val old = bo.versions(boSettings, version = 0)
            val following = launch { old.follow(boSession) }
            boSettings.data.first { 0L in it.asMap().values }
            assertEquals(false, old.isTooOld(boSession).first())

            val new = ann.versions(annSettings, version = 1)
            val raising = launch { new.follow(annSession) }
            old.waitUntilTooOld(boSession)
            assertEquals(false, new.isTooOld(annSession).first())
            boSettings.data.first { 1L in it.asMap().values }
            following.cancel()
            raising.cancel()

            val offline = phones.create(firestorePort = deadPort())
            assertEquals(true, offline.versions(boSettings, version = 0).isTooOld(boSession).first())
            assertEquals(false, offline.versions(boSettings, version = 1).isTooOld(boSession).first())
        }

    @Test
    fun aPhoneThatWasOutWhenTheOthersWereUpdatedHearsOfItOnceItListensAgain() =
        test {
            val members = FirestoreMemberRepository(ann.firestore, clock)
            val old = bo.versions(boSettings, version = 0)
            val following = launch { old.follow(boSession) }
            boSettings.data.first { 0L in it.asMap().values }
            members.remove(annSession, bo.uid)
            Admin.setMinAppVersion(annSession.householdId, 1)
            following.join()
            assertEquals(false, old.isTooOld(boSession).first())

            boSession = boSessions.join(members.invite(annSession).code, "Bo")
            val again = launch { old.follow(boSession) }
            old.waitUntilTooOld(boSession)
            again.cancel()
        }

    @Test
    fun aFullPhoneAlsoAsksForAnUpdate() =
        test {
            Admin.setMinAppVersion(annSession.householdId, 1)
            val old = bo.versions(FullDisk(boSettings), version = 0)
            val following = launch { old.follow(boSession) }
            old.waitUntilTooOld(boSession)
            following.cancel()
        }
}
