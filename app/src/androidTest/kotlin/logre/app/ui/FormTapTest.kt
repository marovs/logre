package logre.app.ui

import android.os.SystemClock
import android.view.View
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.toSize
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import logre.app.R
import logre.app.touch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

/** The button at the bottom of a form moves with the keyboard, and a tap may then land on what took its place. */
@RunWith(AndroidJUnit4::class)
class FormTapTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private var millisToReact by mutableLongStateOf(0)
    private var isInFront = false
    private lateinit var content: View

    private val save = hasText("Save")

    /** Everything must fit on the screen, so not all kinds of choices are there at once. */
    private fun show(describesChoice: Boolean = false) {
        compose.setContent {
            content = checkNotNull(LocalActivity.current).findViewById(android.R.id.content)
            isInFront = LocalWindowInfo.current.isWindowFocused
            LogreTheme {
                CompositionLocalProvider(LocalMillisToReact provides millisToReact) {
                    FormPage("Form", "Save", { calls += "save" }, { calls += "back" }) {
                        Field("Name", "", {})
                        LogreButton("Button", { calls += "button" })
                        LogreButton("Text button", { calls += "text button" }, kind = ButtonKind.TEXT)
                        LogreIconButton(R.drawable.ic_check, "Icon", { calls += "icon" })
                        CardTextButton("Card", { calls += "card" })
                        QuickButton("Quick", "now", { calls += "quick" })
                        ListRow("Row", onClick = { calls += "row" })
                        SwitchRow("Switch", false, { calls += "switch" })
                        if (describesChoice) {
                            DescribedChoice("Choice", listOf(Described(1, "One", "")), null, { calls += "choice" })
                        } else {
                            Choice("Choice", listOf(1 to "One"), null, { calls += "choice" })
                        }
                        PickerField("Picker", "", { calls += "picker" })
                        Confirmation("Confirm", false, { calls += "confirm" })
                    }
                }
            }
        }
        compose.waitUntil(10_000) { isInFront }
    }

    private fun place(matcher: SemanticsMatcher): Offset =
        compose.onNode(matcher).fetchSemanticsNode().run { positionOnScreen + size.toSize().center }

    /** Android's own keyboard isn't there on every emulator, so the form is only told how high it is. */
    private fun keyboard(height: Int) {
        val before = place(save)
        val insets =
            WindowInsetsCompat
                .Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, height))
                .setVisible(WindowInsetsCompat.Type.ime(), height > 0)
                .build()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ViewCompat.dispatchApplyWindowInsets(content, insets)
        }
        compose.waitUntil(10_000) { place(save) != before }
        compose.waitForIdle()
    }

    private fun tapJustAfterKeyboard(
        height: Int,
        point: () -> Offset,
    ): List<String> {
        compose.waitForIdle()
        SystemClock.sleep(5)
        val before = SystemClock.uptimeMillis()
        keyboard(height)
        val now = SystemClock.uptimeMillis()
        millisToReact = now - before
        compose.waitForIdle()
        compose.touch(point(), now)
        return calls.toList().also { calls.clear() }
    }

    private fun tapLater(point: Offset): List<String> {
        millisToReact = 0
        compose.waitForIdle()
        compose.touch(point, SystemClock.uptimeMillis())
        return calls.toList().also { calls.clear() }
    }

    @Test
    fun aTapWhereSaveWasDoesNothingWhenTheKeyboardCloses() {
        show()
        val row = place(hasText("Row"))
        keyboard(HEIGHT)
        keyboard(HEIGHT + (place(save).y - row.y).roundToInt())
        assertEquals(row.y, place(save).y, 2f)
        assertEquals(emptyList<String>(), tapJustAfterKeyboard(0) { row })
        assertEquals(listOf("row"), tapLater(row))
    }

    @Test
    fun saveCountsAtOnceWhereItStandsWhenTheKeyboardHasClosed() {
        show()
        keyboard(HEIGHT)
        keyboard(0)
        millisToReact = LONG
        compose.waitForIdle()
        compose.touch(place(save), SystemClock.uptimeMillis())
        assertEquals(listOf("save"), calls)
    }

    @Test
    fun saveDoesNothingJustAfterItHasComeUpOverSomethingElse() {
        show()
        assertEquals(emptyList<String>(), tapJustAfterKeyboard(HEIGHT) { place(save) })
        assertEquals(listOf("save"), tapLater(place(save)))
    }

    @Test
    fun saveStillWaitsWhenTheKeyboardOnlyGetsALittleLower() {
        show()
        keyboard(HEIGHT)
        keyboard(HEIGHT - 50)
        millisToReact = LONG
        compose.waitForIdle()
        compose.touch(place(save), SystemClock.uptimeMillis())
        assertEquals(emptyList<String>(), calls)
        assertEquals(listOf("save"), tapLater(place(save)))
    }

    @Test
    fun whatIsInTheFormIgnoresATapWhicheverWayTheKeyboardMoves() {
        show()
        val parts =
            listOf("Button", "Text button", "Card", "Quick", "Row", "Switch", "One", "Picker", "Confirm")
                .associateWith { hasText(it, substring = it == "Picker") } + ("Icon" to hasContentDescription("Icon"))
        for ((name, part) in parts) {
            for (height in listOf(LOW, 0)) {
                assertEquals("$name $height", emptyList<String>(), tapJustAfterKeyboard(height) { place(part) })
            }
            assertEquals(name, 1, tapLater(place(part)).size)
        }
    }

    @Test
    fun aDescribedChoiceIgnoresATapWhicheverWayTheKeyboardMoves() {
        show(describesChoice = true)
        val choice = hasText("One")
        for (height in listOf(LOW, 0)) {
            assertEquals(emptyList<String>(), tapJustAfterKeyboard(height) { place(choice) })
        }
        assertEquals(listOf("choice"), tapLater(place(choice)))
    }

    @Test
    fun aTextFieldCanBeTappedAtOnce() {
        show()
        compose.onNode(hasSetTextAction()).assertIsNotFocused()
        tapJustAfterKeyboard(HEIGHT) { place(hasSetTextAction()) }
        compose.onNode(hasSetTextAction()).assertIsFocused()
    }

    private companion object {
        const val HEIGHT = 900
        const val LOW = 200

        /** Longer than the test takes, so that the keyboard also opened just before the tap. */
        const val LONG = 60_000L
    }
}
