package logre.app

import android.content.Context
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import logre.domain.MealKey
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class TodayFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Context>() as LogreApplication

    @Test
    fun dinnerIsLoggedStoredOnTheServerAndStillThereWhenTheAppIsOpenedAgain() {
        val notGiven = app.getString(R.string.not_given_yet)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntilAtLeastOneExists(hasText(notGiven), TIMEOUT_MILLIS)
            compose.onNodeWithText(app.getString(R.string.mark_given)).performClick()
            compose.waitUntilDoesNotExist(hasText(notGiven), TIMEOUT_MILLIS)
            compose.waitUntilDoesNotExist(hasText(app.getString(R.string.not_synced)), TIMEOUT_MILLIS)
        }
        assertStoredOnServer()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntilAtLeastOneExists(hasText(app.getString(R.string.dinner)), TIMEOUT_MILLIS)
            compose.onAllNodesWithText(notGiven).assertCountEquals(0)
        }
    }

    private fun assertStoredOnServer() =
        runBlocking {
            val session = app.sessions.open()
            val key = MealKey.at(app.clock.instant(), session.timeZone, "dinner")
            val saved =
                FirebaseFirestore
                    .getInstance()
                    .document("households/${session.householdId}/dogs/${session.dogId}/meals/${key.id}")
                    .get(Source.SERVER)
                    .await()
            assertTrue(saved.contains("entries.${session.uid}.at"))
        }

    private companion object {
        const val TIMEOUT_MILLIS = 20_000L
    }
}
