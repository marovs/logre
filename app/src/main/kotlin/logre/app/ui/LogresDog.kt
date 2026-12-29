package logre.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.RenderVectorGroup
import androidx.compose.ui.graphics.vector.VectorConfig
import androidx.compose.ui.graphics.vector.VectorProperty
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import logre.app.R
import kotlin.math.PI
import kotlin.math.sin

enum class Wag { WHILE_SHOWN, WHEN_OPENED }

/** Says nothing to TalkBack, so what it stands for must also be in words. */
@Composable
fun LogresDog(
    wag: Wag,
    size: Dp,
    modifier: Modifier = Modifier,
) = WaggingDog(
    drawing = if (isSystemInDarkTheme()) R.drawable.dog_dark else R.drawable.dog_light,
    wag = wag,
    modifier = modifier.size(size),
)

/** In the colour of the words beside it. */
@Composable
fun LogresDogInButton(
    size: Dp,
    modifier: Modifier = Modifier,
) = WaggingDog(
    drawing = R.drawable.dog_button,
    wag = Wag.WHILE_SHOWN,
    modifier = modifier.size(size),
    color = ColorFilter.tint(LocalContentColor.current),
)

@Composable
private fun WaggingDog(
    @DrawableRes drawing: Int,
    wag: Wag,
    modifier: Modifier,
    color: ColorFilter? = null,
) {
    val tail by tailOver(wag)
    val turned = remember { mapOf("tail" to Turned { tail.stem }, "tip" to Turned { tail.tip }) }
    val dog = ImageVector.vectorResource(drawing)
    val painter =
        rememberVectorPainter(
            defaultWidth = dog.defaultWidth,
            defaultHeight = dog.defaultHeight,
            viewportWidth = dog.viewportWidth,
            viewportHeight = dog.viewportHeight,
            name = dog.name,
            tintColor = Color.Unspecified,
            tintBlendMode = BlendMode.SrcIn,
            autoMirror = false,
        ) { _, _ -> RenderVectorGroup(dog.root, turned) }
    Image(painter, contentDescription = null, modifier, colorFilter = color)
}

private class Turned(
    private val degrees: () -> Float,
) : VectorConfig {
    @Suppress("UNCHECKED_CAST")
    override fun <T> getOrDefault(
        property: VectorProperty<T>,
        defaultValue: T,
    ): T = if (property is VectorProperty.Rotation) degrees() as T else defaultValue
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
