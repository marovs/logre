package logre.app.today

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import logre.app.R
import logre.app.ui.ButtonKind
import logre.app.ui.CardTextButton
import logre.app.ui.CardTextButtons
import logre.app.ui.ListRow
import logre.app.ui.LogreButton
import logre.app.ui.LogreTheme
import logre.app.ui.QuickButton
import logre.app.ui.RowCard
import logre.app.ui.UndoButton
import logre.app.ui.ignoresTapsForOthers
import logre.domain.event.Event
import logre.domain.event.toShowFirst

/** The button that logs a trip, and the last trips. Stands under the meals, so that nothing here moves them. */
@Composable
internal fun TripList(
    state: TodayState.Ready,
    shown: ShownDay,
    actions: TripActions,
) {
    val dogId = shown.record.dog.id
    QuickButton(
        stringResource(R.string.toilet),
        tripStatus(state, shown),
        { actions.open(dogId) },
        Modifier.fillMaxWidth().ignoresTapsForOthers(),
    )
    val all = shown.trips.recent
    if (all.isEmpty()) return
    val first = all.toShowFirst()
    var showsAll by rememberSaveable { mutableStateOf(false) }
    val rows =
        (if (showsAll) all else first).map<_, @Composable () -> Unit> { trip ->
            { key(trip.id) { TripRow(state, shown, trip, actions) } }
        }
    RowCard(*rows.toTypedArray())
    if (all.size > first.size) {
        val text = stringResource(if (showsAll) R.string.hide_trips else R.string.show_trips)
        LogreButton(text, { showsAll = !showsAll }, kind = ButtonKind.TEXT)
    }
}

@Composable
private fun TripRow(
    state: TodayState.Ready,
    shown: ShownDay,
    trip: Event,
    actions: TripActions,
) = Column(Modifier.ignoresTapsForOthers(trip)) {
    val dogId = shown.record.dog.id
    val what = what(trip)
    val whole = wholeTrip(state, shown, trip)
    ListRow(
        if (trip.deleted) stringResource(R.string.undone_log, what) else what,
        text = listOfNotNull(whenAndWho(state, shown, trip), trip.note).joinToString("\n"),
    )
    CardTextButtons(Modifier.padding(start = LogreTheme.spacing.l)) {
        UndoButton(whole, isRestore = trip.deleted, trip.version) {
            if (trip.deleted) actions.restore(dogId, trip) else actions.undo(dogId, trip)
        }
        if (!trip.deleted) {
            val change = stringResource(R.string.change)
            val said = stringResource(R.string.label_and_value, change, whole)
            CardTextButton(change, { actions.correct(dogId, trip) }, Modifier.semantics { contentDescription = said })
        }
    }
}
