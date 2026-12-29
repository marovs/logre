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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import logre.app.R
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
import java.io.Serializable
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun LogWeight(
    record: DogRecord,
    today: LocalDate,
    actions: DogActions,
) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    Button(onClick = { isOpen = true }) { Text(stringResource(R.string.log_weight)) }
    if (isOpen) {
        WeightDialog(
            title = stringResource(R.string.log_weight_for, record.dog.name),
            initial = WeightDraft("", today),
            birthDate = record.dog.birthDate,
            today = today,
            onSave = { actions.log(record.dog.id, it) },
            onClose = { isOpen = false },
        )
    }
}

@Composable
internal fun Weights(
    record: DogRecord,
    expected: DogRecord,
    under: Set<Version>,
    today: LocalDate,
    actions: DogActions,
) {
    val review = record.review ?: return
    val deleted = record.weights.filter { it.deleted }
    var showsDeleted by rememberSaveable { mutableStateOf(false) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var correctedId by rememberSaveable { mutableStateOf<String?>(null) }
    Column {
        Text(stringResource(R.string.weights), style = MaterialTheme.typography.titleMedium)
        for (reviewed in review.weights.asReversed()) {
            val isInUse = reviewed.weight.id == review.inUse?.id
            WeightRow(reviewed.weight, status(reviewed.outcome, isInUse), record.householdZone) {
                openId = reviewed.weight.id
            }
        }
        if (deleted.isNotEmpty()) {
            TextButton(onClick = { showsDeleted = !showsDeleted }) {
                Text(stringResource(if (showsDeleted) R.string.hide_deleted else R.string.show_deleted))
            }
        }
        if (showsDeleted) {
            for (weight in deleted.sortedByDescending { it.measuredAt }) {
                WeightRow(weight, R.string.weight_is_deleted, record.householdZone) { openId = weight.id }
            }
        }
    }
    record.weights.find { it.id == openId }?.let { weight ->
        WeightActions(
            dogId = record.dog.id,
            weight = weight,
            outcome = review.outcomeOf(weight.id),
            zone = record.householdZone,
            actions = actions,
            onCorrect = { correctedId = weight.id },
            onClose = { openId = null },
        )
    }
    expected.weights.find { it.id == correctedId }?.let {
        key(it.id) { CorrectWeight(ShownWeight(it, under), record, today, actions) { correctedId = null } }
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
private fun WeightRow(
    weight: Weight,
    @StringRes status: Int?,
    zone: ZoneId,
    onOpen: () -> Unit,
) = Column(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
    Column(Modifier.padding(vertical = 12.dp)) {
        Text(stringResource(R.string.label_and_value, day(weight.day(zone)), kilos(weight.grams)))
        if (status != null) Text(stringResource(status), style = MaterialTheme.typography.bodySmall)
    }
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
