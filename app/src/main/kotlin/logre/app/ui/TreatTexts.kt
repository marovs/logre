package logre.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.domain.event.Treat

/** Such as "Chew, 45 kcal" or "12 g Dry food, 46 kcal". */
@Composable
internal fun treatText(treat: Treat): String {
    val what = treat.food?.let { stringResource(R.string.grams_of, it.grams, treat.name) } ?: treat.name
    return stringResource(R.string.name_and_kcal, what, treat.kcal)
}
