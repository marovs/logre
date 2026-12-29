package logre.app.dog

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import logre.app.R
import logre.app.ui.UndoButton
import logre.app.ui.day
import logre.app.ui.decimalSeparator
import logre.app.ui.kilos
import logre.app.ui.rememberSaved
import logre.domain.dog.DogRecord
import logre.domain.dog.Version
import logre.domain.dog.Weight
import logre.domain.dog.WeightDraft
import logre.domain.dog.WeightOutcome
import logre.domain.dog.kilosText
import logre.domain.dog.outcomeOf
import logre.domain.food.PlanChange
import java.io.Serializable
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@Composable
internal fun LogWeight(
    record: DogRecord,
    expected: DogRecord,
    today: LocalDate,
    actions: DogActions,
) {
    var newId by rememberSaveable { mutableStateOf<String?>(null) }
    Button(onClick = { newId = UUID.randomUUID().toString() }) { Text(stringResource(R.string.log_weight)) }
    val id = newId ?: return
    if (expected.weights.any { it.id == id }) {
        // The dialog comes back after it was saved, if the app was ended before Android noted that it was closed.
        LaunchedEffect(id) { newId = null }
        return
    }
    WeightDialog(
        title = stringResource(R.string.log_weight_for, record.dog.name),
        initial = WeightDraft("", today),
        birthDate = record.dog.birthDate,
        today = today,
        onSave = { actions.log(record.dog.id, id, it) },
        onClose = { newId = null },
    )
}

@Composable
internal fun Weights(
    state: DogState.Ready,
    record: DogRecord,
    /** Takes back the last change made on this phone. */
    lastUndo: Weight?,
    actions: DogActions,
) {
    val review = record.review ?: return
    val dogId = record.dog.id
    val zone = record.householdZone
    val (justDeleted, deleted) =
        record.weights.filter { it.deleted }.partition { it.id in state.undoable.deletedIds }
    val undoable = state.undoable.changes.filterIsInstance<PlanChange.ByWeight>()
    var showsDeleted by rememberSaveable { mutableStateOf(false) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var correctedId by rememberSaveable { mutableStateOf<String?>(null) }
    Column {
        Text(stringResource(R.string.weights), style = MaterialTheme.typography.titleMedium)
        val rows = review.weights.asReversed().map { it.weight to it.outcome } + justDeleted.map { it to null }
        for ((weight, outcome) in rows.sortedByDescending { it.first.measuredAt }) {
            if (outcome == null) {
                DeletedWeight(dogId, weight, zone, actions)
                continue
            }
            val change = undoable.find { it.weight.id == weight.id }
            WeightRow(weight, status(outcome, weight.id == review.inUse?.id), zone, onOpen = { openId = weight.id }) {
                if (change != null) {
                    UndoButton(it, isRestore = false) { actions.undo(dogId, change) }
                } else if (lastUndo?.id == weight.id) {
                    UndoButton(it, isRestore = false) { actions.setDeleted(dogId, weight, deleted = true) }
                }
            }
        }
        if (deleted.isNotEmpty()) {
            TextButton(onClick = { showsDeleted = !showsDeleted }) {
                Text(stringResource(if (showsDeleted) R.string.hide_deleted else R.string.show_deleted))
            }
        }
        if (showsDeleted) {
            for (weight in deleted.sortedByDescending { it.measuredAt }) {
                DeletedWeight(dogId, weight, zone, actions)
            }
        }
    }
    record.weights.find { it.id == openId }?.let { weight ->
        WeightActions(
            dogId = dogId,
            weight = weight,
            outcome = review.outcomeOf(weight.id),
            zone = zone,
            actions = actions,
            onCorrect = { correctedId = weight.id },
            onClose = { openId = null },
        )
    }
    (state.expected ?: record).weights.find { it.id == correctedId }?.let {
        key(it.id) {
            CorrectWeight(ShownWeight(it, state.under), record, state.today, actions) { correctedId = null }
        }
    }
}

private data class ShownWeight(
    val weight: Weight,
    val under: Set<Version>,
) : Serializable

@Composable
private fun CorrectWeight(
    opened: ShownWeight,
    record: DogRecord,
    today: LocalDate,
    actions: DogActions,
    onClose: () -> Unit,
) {
    val form by rememberSaved { opened }
    val shown = form.weight
    WeightDialog(
        title = stringResource(R.string.correct_weight, record.dog.name),
        initial = WeightDraft(kilosText(shown.grams, decimalSeparator), shown.day(record.householdZone)),
        birthDate = record.dog.birthDate,
        today = today,
        onSave = { actions.correct(record.dog.id, shown, form.under, it) },
        onClose = onClose,
    )
}

internal fun Weight.day(zone: ZoneId) = measuredAt.atZone(zone).toLocalDate()

@StringRes
private fun status(
    outcome: WeightOutcome,
    isInUse: Boolean,
): Int? =
    when (outcome) {
        WeightOutcome.ACCEPTED -> if (isInUse) R.string.weight_in_use else null
        WeightOutcome.REFUSED -> R.string.weight_refused
        WeightOutcome.HELD_ENTERED_LATE -> R.string.weight_late
        WeightOutcome.HELD_SLIGHTLY_LOWER -> R.string.weight_slightly_lower
        WeightOutcome.HELD_LOWER -> R.string.weight_lower
        WeightOutcome.HELD_UNUSUAL_GAIN -> R.string.weight_gain
        WeightOutcome.HELD_UNEXPECTED_FIRST -> R.string.weight_unexpected
    }

@Composable
private fun DeletedWeight(
    dogId: String,
    weight: Weight,
    zone: ZoneId,
    actions: DogActions,
) = WeightRow(weight, R.string.weight_is_deleted, zone, onOpen = null) {
    UndoButton(it, isRestore = true) { actions.setDeleted(dogId, weight, deleted = false) }
}

@Composable
private fun WeightRow(
    weight: Weight,
    @StringRes status: Int?,
    zone: ZoneId,
    onOpen: (() -> Unit)?,
    undo: @Composable (what: String) -> Unit,
) = Column {
    val what = stringResource(R.string.label_and_value, day(weight.day(zone)), kilos(weight.grams))
    val opens = if (onOpen == null) Modifier else Modifier.clickable(onClick = onOpen)
    Column(Modifier.fillMaxWidth().then(opens).padding(vertical = 12.dp)) {
        Text(what)
        if (status != null) Text(stringResource(status), style = MaterialTheme.typography.bodySmall)
    }
    undo(what)
    HorizontalDivider()
}

@Composable
private fun WeightActions(
    dogId: String,
    weight: Weight,
    outcome: WeightOutcome?,
    zone: ZoneId,
    actions: DogActions,
    onCorrect: () -> Unit,
    onClose: () -> Unit,
) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(stringResource(R.string.label_and_value, day(weight.day(zone)), kilos(weight.grams))) },
    text = {
        @Composable
        fun action(
            @StringRes text: Int,
            onClick: () -> Unit,
        ) = TextButton(
            onClick = {
                onClose()
                onClick()
            },
        ) { Text(stringResource(text)) }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (weight.deleted) {
                action(R.string.restore) { actions.setDeleted(dogId, weight, deleted = false) }
            } else {
                if (outcome != WeightOutcome.ACCEPTED) {
                    action(R.string.use_weight) { actions.decide(dogId, weight, use = true) }
                }
                if (outcome != WeightOutcome.REFUSED) {
                    action(R.string.do_not_use_weight) { actions.decide(dogId, weight, use = false) }
                }
                action(R.string.correct, onCorrect)
                action(R.string.delete) { actions.setDeleted(dogId, weight, deleted = true) }
            }
        }
    },
    confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.close)) } },
)
