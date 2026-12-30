package logre.app.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.domain.event.Happened
import logre.domain.event.Stool
import logre.domain.event.Toilet
import logre.domain.event.happened

@StringRes
internal fun Happened.label(): Int =
    when (this) {
        Happened.PEE -> R.string.pee
        Happened.POOP -> R.string.poo
        Happened.BOTH -> R.string.pee_and_poo
        Happened.NOTHING -> R.string.nothing_happened
    }

@StringRes
internal fun Stool.label(): Int =
    when (this) {
        Stool.FIRM -> R.string.stool_firm
        Stool.SOFT -> R.string.stool_soft
        Stool.LOOSE -> R.string.stool_loose
    }

/** Such as "Poo, loose, accident". */
@Composable
internal fun toiletText(toilet: Toilet): String {
    val more = listOf(toilet.stool?.takeIf { toilet.poop }?.label(), R.string.accident.takeIf { toilet.accident })
    val first = stringResource(toilet.happened.label())
    return (listOf(first) + more.filterNotNull().map { stringResource(it).lowercase() }).joinToString()
}
