package logre.app

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.flowOf
import logre.app.data.LogKeeper
import logre.app.data.Unsaved
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NewEnoughTest {
    @get:Rule
    val compose = createComposeRule()

    private val nothingLost =
        object : LogKeeper {
            override fun observe() = flowOf(Unsaved())

            override fun tryAgain(id: String) = Unit

            override fun forget(id: String) = Unit
        }

    @Test
    fun `no amounts are shown until the phone knows that it is new enough, nor when it is too old`() {
        var isTooOld by mutableStateOf<Boolean?>(null)
        compose.setContent { NewEnough(isTooOld, nothingLost) { Text("62 g") } }
        compose.onNodeWithText("62 g").assertDoesNotExist()
        isTooOld = false
        compose.onNodeWithText("62 g").assertExists()
        isTooOld = true
        compose.onNodeWithText("62 g").assertDoesNotExist()
        compose.onNodeWithText("Update Logre on this phone").assertExists()
    }
}
