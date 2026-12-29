package logre.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private const val SECOND = 1_000L
private const val FRAME = 16L

@RunWith(AndroidJUnit4::class)
class LogresDogTest {
    private class Motion : MotionDurationScale {
        override var scaleFactor by mutableFloatStateOf(1f)
    }

    private val motion = Motion()

    @get:Rule
    val compose = createComposeRule(ComposeUiTestConfig(motion))

    private val page = Color.White

    private fun show(dog: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { Box(Modifier.testTag("dog").background(page)) { dog() } }
        compose.mainClock.advanceTimeByFrame()
    }

    private fun <T> look(at: (Bitmap) -> T): T = at(compose.onNodeWithTag("dog").captureToImage().asAndroidBitmap())

    private fun pixels(
        bitmap: Bitmap,
        width: Int = bitmap.width,
        height: Int = bitmap.height,
        x: Int = 0,
        y: Int = 0,
    ) = IntArray(width * height).also { bitmap.getPixels(it, 0, width, x, y, width, height) }

    private fun picture() = look { pixels(it).contentHashCode() }

    private fun <T> during(
        millis: Long,
        see: () -> T,
    ): List<T> =
        (0 until millis step 5 * FRAME).map {
            compose.mainClock.advanceTimeBy(5 * FRAME)
            see()
        }

    private fun picturesFor(millis: Long) = during(millis, ::picture)

    @Test
    fun itWagsForAsLongAsSomethingLoads() {
        show { LogresDog(Wag.WHILE_SHOWN, 100.dp) }
        compose.mainClock.advanceTimeBy(60 * SECOND)
        assertTrue(picturesFor(SECOND).toSet().size > 5)
    }

    @Test
    fun itWagsWhenThePageOpensAndThenStandsStill() {
        show { LogresDog(Wag.WHEN_OPENED, 100.dp) }
        val atRest = picture()
        assertTrue(picturesFor(SECOND).toSet().size > 5)
        compose.mainClock.advanceTimeBy(2 * SECOND)
        assertEquals(setOf(atRest), picturesFor(SECOND).toSet())
    }

    @Test
    fun itStandsStillWhenAnimationsAreTurnedOff() {
        motion.scaleFactor = 0f
        show { LogresDog(Wag.WHILE_SHOWN, 100.dp) }
        val atRest = picture()
        assertTrue(look { pixels(it).toSet().size } > 5)
        assertEquals(setOf(atRest), picturesFor(SECOND).toSet())
    }

    @Test
    fun itStopsWhenAnimationsAreTurnedOffMeanwhile() {
        show { LogresDog(Wag.WHILE_SHOWN, 100.dp) }
        val atRest = picture()
        assertTrue(picturesFor(SECOND).toSet().size > 5)
        compose.runOnUiThread { motion.scaleFactor = 0f }
        compose.mainClock.advanceTimeBy(5 * FRAME)
        assertEquals(setOf(atRest), picturesFor(SECOND).toSet())
    }

    @Test
    fun itWagsInAButton() {
        show { LogresDogInButton(20.dp, Color.Black) }
        assertTrue(picturesFor(SECOND).toSet().size > 5)
    }

    @Test
    fun theTailIsNeverCutOff() = assertNothingIsCutOff { LogresDog(Wag.WHILE_SHOWN, 200.dp) }

    @Test
    @Config(qualifiers = "+night")
    fun theTailIsNeverCutOffInDarkMode() = assertNothingIsCutOff { LogresDog(Wag.WHILE_SHOWN, 200.dp) }

    @Test
    fun theTailIsNeverCutOffInAButton() = assertNothingIsCutOff { LogresDogInButton(200.dp, Color.Black) }

    private fun assertNothingIsCutOff(dog: @Composable () -> Unit) {
        show(dog)
        val atTheEdge =
            during(2 * SECOND) {
                look {
                    val right = it.width - 1
                    val bottom = it.height - 1
                    pixels(it, width = 1).toSet() + pixels(it, width = 1, x = right).toSet() +
                        pixels(it, height = 1).toSet() + pixels(it, height = 1, y = bottom).toSet()
                }
            }
        assertEquals(setOf(setOf(android.graphics.Color.WHITE)), atTheEdge.toSet())
    }

    @Test
    fun itKeepsItsSizeAndIsNeitherReadNorTapped() {
        compose.mainClock.autoAdvance = false
        compose.setContent { Box(Modifier.testTag("dog")) { LogresDog(Wag.WHILE_SHOWN, 100.dp) } }
        repeat(10) {
            compose.mainClock.advanceTimeBy(5 * FRAME)
            compose.onNodeWithTag("dog").assertWidthIsEqualTo(100.dp).assertHeightIsEqualTo(100.dp)
        }
        val dog = compose.onNodeWithTag("dog", useUnmergedTree = true).fetchSemanticsNode()
        val said = dog.withAllBelow().flatMap { node -> node.config.map { it.key } }.toSet()
        assertEquals(setOf(SemanticsProperties.TestTag, SemanticsProperties.Shape), said)
    }

    @Test
    fun theHappyWagIsThreeSwingsInAboutTwoSeconds() {
        val tails = (0..2_100L).map { Tail.whenOpened(it * 1_000_000) }
        assertEquals(3, tails.map { it.stem < 0 }.zipWithNext().count { (before, now) -> !before && now })
        assertTrue(tails.all { it.stem in -22f..24f && it.tip in -14f..14f })
        assertTrue(tails.minOf { it.stem } < -21 && tails.maxOf { it.stem } > 23)
        assertEquals(Tail.STILL, tails.first())
        assertEquals(Tail.STILL, tails.last())
        assertFalse(tails.zipWithNext().any { (before, now) -> kotlin.math.abs(before.stem - now.stem) > 1 })
    }

    private fun SemanticsNode.withAllBelow(): List<SemanticsNode> =
        listOf(this) + children.flatMap { it.withAllBelow() }
}
