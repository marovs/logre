package logre.app.today

import androidx.annotation.StringRes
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

/** What happens besides meals: a button for each kind, with the last ones. Under the meals, which it never moves. */
@Composable
internal fun EventList(
    state: TodayPage,
    shown: ShownDay,
    actions: TodayActions,
) {
    TripLog(state, shown, actions)
    SleepLog(state, shown, actions)
    ExerciseLog(state, shown, actions)
    TreatLog(state, shown, actions)
}

@Composable
internal fun TripLog(
    state: TodayPage,
    shown: ShownDay,
    actions: TodayActions,
) = Log(R.string.toilet, tripStatus(state, shown), state, shown, shown.events.trips, actions.trips)

@Composable
internal fun SleepLog(
    state: TodayPage,
    shown: ShownDay,
    actions: TodayActions,
) = Log(R.string.sleep, sleepStatus(state, shown), state, shown, shown.events.naps, actions.naps)

@Composable
internal fun ExerciseLog(
    state: TodayPage,
    shown: ShownDay,
    actions: TodayActions,
) = Log(R.string.activity, exerciseStatus(state, shown), state, shown, shown.events.exercises, actions.exercises)

@Composable
internal fun TreatLog(
    state: TodayPage,
    shown: ShownDay,
    actions: TodayActions,
) = Log(R.string.treats, treatStatus(state, shown), state, shown, shown.events.treats, actions.treats)

@Composable
private fun Log(
    @StringRes name: Int,
    status: String,
    state: TodayPage,
    shown: ShownDay,
    events: List<Event>,
    actions: EventActions,
) {
    val modifier = Modifier.fillMaxWidth().ignoresTapsForOthers()
    QuickButton(stringResource(name), status, { actions.open(shown.record.dog.id) }, modifier)
    EventRows(state, shown, events, actions)
}

@Composable
private fun EventRows(
    state: TodayPage,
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
    state: TodayPage,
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
