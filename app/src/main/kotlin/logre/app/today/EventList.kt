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

/** The buttons that log trips and treats, each with the last ones. Under the meals, so that nothing here moves them. */
@Composable
internal fun EventList(
    state: TodayState.Ready,
    shown: ShownDay,
    actions: TodayActions,
) {
    val dogId = shown.record.dog.id
    val modifier = Modifier.fillMaxWidth().ignoresTapsForOthers()
    QuickButton(stringResource(R.string.toilet), tripStatus(state, shown), { actions.trips.open(dogId) }, modifier)
    EventRows(state, shown, shown.events.trips, actions.trips)
    QuickButton(stringResource(R.string.treats), treatStatus(state, shown), { actions.treats.open(dogId) }, modifier)
    EventRows(state, shown, shown.events.treats, actions.treats)
}

@Composable
private fun EventRows(
    state: TodayState.Ready,
    shown: ShownDay,
    all: List<Event>,
    actions: EventActions,
) {
    if (all.isEmpty()) return
    val first = all.toShowFirst()
    var showsAll by rememberSaveable { mutableStateOf(false) }
    val rows =
        (if (showsAll) all else first).map<_, @Composable () -> Unit> { event ->
            { key(event.id) { EventRow(state, shown, event, actions) } }
        }
    RowCard(*rows.toTypedArray())
    if (all.size > first.size) {
        val text = stringResource(if (showsAll) R.string.hide_events else R.string.show_events)
        LogreButton(text, { showsAll = !showsAll }, kind = ButtonKind.TEXT)
    }
}

@Composable
private fun EventRow(
    state: TodayState.Ready,
    shown: ShownDay,
    event: Event,
    actions: EventActions,
) = Column(Modifier.ignoresTapsForOthers(event)) {
    val dogId = shown.record.dog.id
    val what = what(event)
    val whole = wholeEvent(state, shown, event)
    ListRow(
        if (event.deleted) stringResource(R.string.undone_log, what) else what,
        text = listOfNotNull(whenAndWho(state, shown, event), event.note).joinToString("\n"),
    )
    CardTextButtons(Modifier.padding(start = LogreTheme.spacing.l)) {
        UndoButton(whole, isRestore = event.deleted, event.version) {
            if (event.deleted) actions.restore(dogId, event) else actions.undo(dogId, event)
        }
        if (!event.deleted) {
            val change = stringResource(R.string.change)
            val said = stringResource(R.string.label_and_value, change, whole)
            CardTextButton(change, { actions.correct(dogId, event) }, Modifier.semantics { contentDescription = said })
        }
    }
}
