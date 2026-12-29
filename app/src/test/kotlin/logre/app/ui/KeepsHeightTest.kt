package logre.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What stands under a line may not move when the line changes. Otherwise a tap can log the wrong meal. */
@RunWith(AndroidJUnit4::class)
class KeepsHeightTest {
    @get:Rule
    val compose = createComposeRule()

    private var language by mutableStateOf("nb")
    private var fontScale by mutableStateOf(1f)
    private var width by mutableIntStateOf(411)

    private fun show(content: @Composable () -> Unit) =
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(DpSize(width.dp, 900.dp)) then
                    DeviceConfigurationOverride.FontScale(fontScale) then
                    DeviceConfigurationOverride.Locales(LocaleList(language)),
            ) {
                LogreTheme {
                    Column {
                        content()
                        Text("under", Modifier.testTag("under"))
                    }
                }
            }
        }

    private fun under() =
        compose
            .onNodeWithTag("under")
            .fetchSemanticsNode()
            .positionInRoot.y

    private fun assertStill(
        states: Int,
        onShow: (Int) -> Unit,
    ) {
        val heights = mutableSetOf<Float>()
        for (toLanguage in listOf("nb", "en")) {
            for (toScale in listOf(1f, 1.3f, 2f)) {
                for (toWidth in listOf(320, 360, 411)) {
                    language = toLanguage
                    fontScale = toScale
                    width = toWidth
                    val places =
                        List(states) {
                            onShow(it)
                            under()
                        }
                    assertEquals("$toLanguage, $toScale, $toWidth dp: $places", 1, places.toSet().size)
                    heights += places.first()
                }
            }
        }
        assertTrue("The setup changes nothing: $heights", heights.size > 6)
    }

    @Test
    fun nothingMovesWhenTheStatusChanges() {
        var state by mutableIntStateOf(0)
        show {
            val all = sampleStatuses()
            StatusLine(all[state], all)
        }
        assertStill(states = 6) { state = it }
    }

    @Test
    fun nothingMovesWhenAMessageComesOrGoes() {
        var state by mutableIntStateOf(0)
        show {
            val all = sampleLineMessages()
            MessageLine((listOf(null) + all)[state], all, none = "Ingen beskjeder", view = "Vis", onView = {})
        }
        assertStill(states = 3) { state = it }
    }

    @Test
    fun aTextNobodyThoughtOfIsNotCutOff() {
        val long = "Sist matet 12:10 av noen med et svært langt navn ".repeat(4)
        fontScale = 2f
        show { KeepsHeight(alternatives = { Text("kort") }, Modifier.testTag("line")) { Text(long) } }
        val layouts = mutableListOf<TextLayoutResult>()
        compose
            .onNodeWithText(
                long,
            ).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        assertFalse(layouts.single().hasVisualOverflow)
        val height =
            compose
                .onNodeWithTag("line")
                .fetchSemanticsNode()
                .size.height
        assertEquals(layouts.single().size.height, height)
    }

    @Test
    fun whatIsNotShownCannotBeTappedReadAloudOrReachedWithAKeyboard() {
        val taps = mutableListOf<String>()
        show {
            Box(Modifier.testTag("line")) {
                KeepsHeight(
                    alternatives = {
                        Button({ taps += "hidden" }, Modifier.fillMaxWidth().height(200.dp)) { Text("Gitt") }
                    },
                    Modifier.fillMaxWidth(),
                ) { Text("Gitt 07:05 av Bo") }
            }
        }
        val line = compose.onNodeWithTag("line")
        val size = line.fetchSemanticsNode().size
        assertTrue("$size", size.height > 0)
        for (x in listOf(0.1f, 0.5f, 0.9f)) {
            for (y in listOf(0.1f, 0.5f, 0.9f)) {
                line.performTouchInput {
                    down(Offset(width * x, height * y))
                    up()
                }
            }
        }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), taps)
        compose.onAllNodes(hasText("Gitt")).assertCountEquals(0)
        compose.onAllNodes(isFocusable()).assertCountEquals(0)
        // TalkBack and the keyboard skip what isn't placed.
        val hidden = compose.onAllNodes(hasText("Gitt") or isFocusable(), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(hidden.isNotEmpty() && hidden.none { it.layoutInfo.isPlaced })
    }
}
