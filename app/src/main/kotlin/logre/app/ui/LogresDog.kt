package logre.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import logre.app.R
import kotlin.math.PI
import kotlin.math.sin

private const val LARGEST_TEXT = 1.3f
internal const val LOGRES_DOG = "Logre's dog"

internal enum class Wag { WHILE_SHOWN, WHEN_OPENED }

/** Says nothing to TalkBack, so what it stands for must also be in words. */
@Composable
internal fun LogresDog(
    wag: Wag,
    size: Dp,
    modifier: Modifier = Modifier,
) = WaggingDog(
    drawing = if (isSystemInDarkTheme()) R.drawable.dog_dark else R.drawable.dog_light,
    wag = wag,
    modifier = modifier.size(size),
)

@Composable
internal fun isRoomForDog() = LocalDensity.current.fontScale <= LARGEST_TEXT

/** Says hello when a page opens. Large text needs the room itself. */
@Composable
internal fun DogOnPage() {
    if (isRoomForDog()) LogresDog(Wag.WHEN_OPENED, 148.dp)
}

@Composable
internal fun LogresDogInButton(
    size: Dp,
    color: Color,
    modifier: Modifier = Modifier,
) = WaggingDog(
    drawing = R.drawable.dog_button,
    wag = Wag.WHILE_SHOWN,
    modifier = modifier.size(size),
    color = ColorFilter.tint(color),
)

@Composable
private fun WaggingDog(
    @DrawableRes drawing: Int,
    wag: Wag,
    modifier: Modifier,
    color: ColorFilter? = null,
) {
    val tail by tailOver(wag)
    val whole = ImageVector.vectorResource(drawing)
    val dog = remember(whole) { DogInParts(whole) }
    Box(modifier.testTag(LOGRES_DOG)) {
        Box(Modifier.matchParentSize().turned(dog.stemTurns) { tail.stem }) {
            Part(dog.stem, color)
            Part(dog.tip, color, Modifier.turned(dog.tipTurns) { tail.tip })
        }
        Part(dog.body, color)
    }
}

@Composable
private fun Part(
    part: ImageVector,
    color: ColorFilter?,
    modifier: Modifier = Modifier,
) = Image(rememberVectorPainter(part), contentDescription = null, modifier.fillMaxSize(), colorFilter = color)

private fun Modifier.turned(
    around: TransformOrigin,
    degrees: () -> Float,
) = graphicsLayer {
    transformOrigin = around
    rotationZ = degrees()
}

/** Each part is drawn once and then only turned, which is less work than to draw the whole dog for every frame. */
private class DogInParts(
    private val whole: ImageVector,
) {
    private val all = whole.root.filterIsInstance<VectorGroup>().single()
    private val tail = all.group("tail")
    private val end = tail.group("tip")
    val body = only(all)
    val stem = only(tail)
    val tip = only(end)
    val stemTurns = pivotOf(tail)
    val tipTurns = pivotOf(end)

    private fun VectorGroup.group(name: String) = filterIsInstance<VectorGroup>().single { it.name == name }

    private fun pivotOf(group: VectorGroup) =
        TransformOrigin(
            (group.pivotX + all.translationX) / whole.viewportWidth,
            (group.pivotY + all.translationY) / whole.viewportHeight,
        )

    /** The shapes that lie directly in [group]. */
    private fun only(group: VectorGroup) =
        ImageVector
            .Builder(
                defaultWidth = whole.defaultWidth,
                defaultHeight = whole.defaultHeight,
                viewportWidth = whole.viewportWidth,
                viewportHeight = whole.viewportHeight,
            ).group(translationX = all.translationX, translationY = all.translationY) {
                for (shape in group.filterIsInstance<VectorPath>()) {
                    addPath(
                        pathData = shape.pathData,
                        pathFillType = shape.pathFillType,
                        fill = shape.fill,
                        stroke = shape.stroke,
                        strokeLineWidth = shape.strokeLineWidth,
                        strokeLineCap = shape.strokeLineCap,
                        strokeLineJoin = shape.strokeLineJoin,
                    )
                }
            }.build()
}

@Composable
private fun tailOver(wag: Wag): State<Tail> =
    produceState(Tail.STILL, wag) {
        val motion = coroutineContext[MotionDurationScale]
        snapshotFlow { motion?.scaleFactor != 0f }.distinctUntilChanged().collectLatest { moves ->
            value = Tail.STILL
            if (moves) {
                when (wag) {
                    Wag.WHILE_SHOWN -> {
                        val start = withInfiniteAnimationFrameNanos { it }
                        while (true) value = withInfiniteAnimationFrameNanos { Tail.whileShown(it - start) }
                    }
                    Wag.WHEN_OPENED -> {
                        val start = withFrameNanos { it }
                        do {
                            val passed = withFrameNanos { it - start }
                            value = Tail.whenOpened(passed)
                        } while (passed < Tail.SHORT_WAG)
                    }
                }
            }
        }
    }

/** How far the tail and its tip are turned, in degrees. */
internal data class Tail(
    val stem: Float,
    val tip: Float,
) {
    companion object {
        private const val SECOND = 1_000_000_000L
        private const val SWING = SECOND * 68 / 100
        private const val TIP_LATER = SECOND * 7 / 100
        private const val EASING = SECOND / 4
        const val SHORT_WAG = 3 * SWING
        val STILL = Tail(0f, 0f)

        fun whileShown(nanos: Long) = at(nanos, nanos)

        fun whenOpened(nanos: Long) = at(nanos, minOf(nanos, SHORT_WAG - nanos))

        /** [fromRest] is the time to the nearest moment when it stands still. */
        private fun at(
            nanos: Long,
            fromRest: Long,
        ): Tail {
            val strength = (fromRest.toFloat() / EASING).coerceIn(0f, 1f)
            if (strength == 0f) return STILL
            return Tail(strength * (1f - 23f * wave(nanos)), strength * -14f * wave(nanos - TIP_LATER))
        }

        private fun wave(nanos: Long) = sin(2 * PI * nanos.mod(SWING) / SWING).toFloat()
    }
}
