package logre.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import logre.app.data.LogKeeper
import logre.app.data.Unsaved
import logre.app.ui.BarPart
import logre.app.ui.BottomBar
import logre.app.ui.ignoresTapsForOthers
import logre.app.unsaved.UnsavedBar

/** Around every screen, so that nobody misses that a log was lost. [bar] is always at the very bottom. */
@Composable
internal fun Frame(
    logs: LogKeeper,
    bar: (@Composable () -> Unit)? = null,
    screen: @Composable () -> Unit,
) = Column {
    val unsaved by remember(logs) { logs.observe() }.collectAsStateWithLifecycle(Unsaved())
    val isShown = unsaved != Unsaved()
    Box(Modifier.weight(1f).isAbove(bar != null || isShown)) { screen() }
    Box(Modifier.isAbove(bar != null).ignoresTapsForOthers((bar != null) to isShown)) {
        UnsavedBar(unsaved, logs::tryAgain, logs::forget)
    }
    bar?.invoke()
}

/** Leaves the room for Android's own buttons to what is below. */
@Composable
private fun Modifier.isAbove(something: Boolean) =
    consumeWindowInsets(
        if (something) WindowInsets.navigationBars.only(WindowInsetsSides.Bottom) else WindowInsets(),
    )

/** It comes where *Save* was, so a second tap on that must not change the page. */
@Composable
internal fun PartBar(
    chosen: Part,
    dogName: String?,
    onChoose: (Part) -> Unit,
) {
    val parts =
        Part.entries.map {
            when (it) {
                Part.TODAY -> BarPart(stringResource(R.string.today), R.drawable.ic_home, R.drawable.ic_home_filled)
                Part.DOG ->
                    BarPart(dogName ?: stringResource(R.string.dogs), R.drawable.ic_pets, R.drawable.ic_pets)
                Part.HOUSEHOLD ->
                    BarPart(stringResource(R.string.household), R.drawable.ic_group, R.drawable.ic_group_filled)
            }
        }
    BottomBar(parts, chosen.ordinal, { onChoose(Part.entries[it]) }, Modifier.ignoresTapsForOthers())
}
