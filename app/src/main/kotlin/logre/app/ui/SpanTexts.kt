package logre.app.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.domain.event.Event
import logre.domain.event.Exercise
import logre.domain.event.ExerciseKind
import java.time.Duration

private const val HOUR = 60

@StringRes
internal fun ExerciseKind.label(): Int =
    when (this) {
        ExerciseKind.WALK -> R.string.walk
        ExerciseKind.PLAY -> R.string.play
        ExerciseKind.TRAINING -> R.string.training
        ExerciseKind.OTHER -> R.string.other_activity
    }

/** Such as "1 h 5 min". */
@Composable
internal fun lengthText(minutes: Long): String {
    val (hours, rest) = (minutes / HOUR).toInt() to (minutes % HOUR).toInt()
    return when {
        hours == 0 -> stringResource(R.string.length_minutes, rest)
        rest == 0 -> stringResource(R.string.length_hours, hours)
        else -> stringResource(R.string.length_hours_and_minutes, hours, rest)
    }
}

/** Such as "Nap, 1 h 5 min", "Nap, not ended" or "Walk". */
@Composable
internal fun spanText(event: Event): String {
    val exercise = event.details as? Exercise
    val what = stringResource(exercise?.kind?.label() ?: R.string.nap)
    val end = event.endedAt
    val length =
        when {
            end != null -> lengthText(Duration.between(event.startedAt, end).toMinutes().coerceAtLeast(0))
            exercise == null -> stringResource(R.string.not_ended)
            else -> return what
        }
    return stringResource(R.string.name_and_time, what, length)
}
