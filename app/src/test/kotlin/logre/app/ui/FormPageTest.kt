package logre.app.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FormPageTest {
    @get:Rule
    val compose = createComposeRule()

    private var saved = 0
    private var isSaving by mutableStateOf(false)
    private var wrong by mutableStateOf(emptySet<Int>())
    private var answer by mutableStateOf<String?>(null)
    private var mustWait by mutableStateOf(false)
    private var wrongWhenSaved = emptySet<Int>()

    private fun show() =
        compose.setContent {
            LogreTheme {
                val save = {
                    saved += 1
                    wrong = wrongWhenSaved
                }
                val mistake = "Something is wrong".takeIf { wrong.isNotEmpty() }
                val obstacle: @Composable ColumnScope.() -> Unit = { Text("Wait") }
                FormPage(
                    "Title",
                    "Save",
                    save,
                    onBack = {},
                    isSaveEnabled = !mustWait,
                    isSaving = isSaving,
                    problem = answer,
                    mistake = mistake,
                    obstacle = obstacle.takeIf { mustWait },
                ) {
                    for (index in 0..29) {
                        Field("Field $index", "", {}, problem = if (index in wrong) "Wrong $index" else null)
                    }
                }
            }
        }

    @Test
    fun savingMovesToTheFirstMistake() {
        wrongWhenSaved = setOf(3, 5, 25)
        show()
        compose.onNodeWithText("Field 29").performScrollTo()
        compose.onNodeWithText("Field 3").assertIsNotDisplayed()
        compose.onNodeWithText("Save").assertIsDisplayed().performClick()
        compose.onNodeWithText("Wrong 3", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Wrong 25", useUnmergedTree = true).assertIsNotDisplayed()
        wrongWhenSaved = setOf(25)
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Wrong 25", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun whatStopsSavingIsSeenWhenItComes() {
        show()
        compose.onNodeWithText("Field 29").performScrollTo()
        mustWait = true
        compose.onNodeWithText("Wait").assertIsDisplayed()
        compose.onNodeWithText("Save").assertIsNotEnabled().assertIsDisplayed()
    }

    @Test
    fun whatIsWrongAgainWhileTypingDoesNotMoveTheForm() {
        wrongWhenSaved = setOf(25)
        show()
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Field 25").assertIsDisplayed()
        for (each in listOf(emptySet(), setOf(25), emptySet())) {
            wrong = each
            compose.onNodeWithText("Field 25").assertIsDisplayed()
        }
    }

    @Test
    fun whatTheServerSaysIsSeenWhenItComes() {
        show()
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Field 29").performScrollTo().assertIsDisplayed()
        answer = "Nobody answers"
        compose.onNodeWithText("Nobody answers").assertIsDisplayed()
    }

    @Test
    fun savingCannotBeAskedForTwice() {
        show()
        isSaving = true
        compose.onNodeWithText("Save").assertIsNotEnabled().performClick()
        assertEquals(0, saved)
    }
}
