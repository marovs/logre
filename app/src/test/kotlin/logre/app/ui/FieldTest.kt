package logre.app.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A field that is ready for typing goes on where the text ends. Otherwise 4.3 becomes 14.3. */
@RunWith(AndroidJUnit4::class)
class FieldTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var typed = ""
    private var fill: (String) -> Unit = {}

    private fun show(first: String) =
        compose.runOnUiThread {
            compose.activity.setContent {
                LogreTheme {
                    var typed by rememberSaveable { mutableStateOf(first) }
                    this@FieldTest.typed = typed
                    fill = { typed = it }
                    Field("Weight", typed, { typed = it }, Modifier.isReadyForTyping())
                }
            }
        }

    private fun field() = compose.onNode(hasSetTextAction())

    @Test
    fun typingGoesOnAfterWhatIsThere() {
        show("4.3")
        field().assertIsFocused().performTextInput("1")
        field().assertTextContains("4.31")
    }

    @Test
    fun whatIsTypedAndDeletedBeforeTheScreenIsDrawnIsGone() {
        show("4")
        field().performTextInputSelection(TextRange.Zero)
        val type = checkNotNull(field().fetchSemanticsNode().config[SemanticsActions.SetText].action)
        compose.runOnUiThread {
            assertTrue(type(AnnotatedString("43")) && type(AnnotatedString("4")))
        }
        compose.waitForIdle()
        assertEquals("4", typed)
    }

    /** Such as *Share equally*, which fills in the shares. */
    @Test
    fun typingGoesOnAfterWhatTheFormFilledIn() {
        show("40")
        field().performTextReplacement("5")
        compose.runOnUiThread { fill("34") }
        field().performTextInput("0")
        field().assertTextContains("340")
    }

    @Test
    fun typingGoesOnAfterThePhoneIsTurned() {
        show("")
        field().performTextInput("12")
        compose.activityRule.scenario.recreate()
        show("")
        field().assertTextContains("12").assertIsFocused().performTextInput(",5")
        field().assertTextContains("12,5")
    }
}
