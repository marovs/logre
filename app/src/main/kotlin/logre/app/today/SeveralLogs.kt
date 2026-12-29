package logre.app.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import logre.app.R
import logre.app.ui.ButtonRow
import logre.app.ui.CardTextButtons
import logre.app.ui.LogreButton
import logre.app.ui.LogreTheme
import logre.app.ui.Sign
import logre.app.ui.Small
import logre.domain.meal.MealEntry
import logre.domain.meal.MealStatus
import logre.domain.meal.Resolution

/** A meal that more than one person has logged. It is higher than the other cards, because nothing may be left out. */
@Composable
internal fun SeveralLogs(
    status: MealStatus,
    card: CardActions,
) = Column(
    Modifier.padding(top = LogreTheme.spacing.xs),
    verticalArrangement = Arrangement.spacedBy(LogreTheme.spacing.xs),
) {
    when (status) {
        MealStatus.NotLogged, MealStatus.Unreadable -> Unit
        is MealStatus.Logged -> {
            Log(status.entry, card)
            Others(status.others, card)
            if (status.others.any { it.state == MealEntry.State.GIVEN }) ChangeAnswer(card)
        }
        is MealStatus.LoggedBySeveral -> {
            FedTwiceQuestion(card)
            for (entry in status.entries) key(entry.key) { Log(entry, card) }
            Others(status.skipped, card)
        }
        is MealStatus.GivenTwice -> {
            Text(stringResource(R.string.was_fed_twice), fontWeight = FontWeight.Bold)
            for (entry in status.entries) key(entry.key) { Log(entry, card) }
            Others(status.skipped, card)
            ChangeAnswer(card)
        }
    }
    if (card.isFedByOthers) {
        CardTextButtons { MealButton(card, stringResource(R.string.fed_too)) { card.open() } }
    }
    for (entry in card.shown.meal.undone()) {
        key(entry.key) { Undone(entry, card) }
    }
}

@Composable
private fun FedTwiceQuestion(card: CardActions) {
    val error = MaterialTheme.colorScheme.error
    Row(horizontalArrangement = Arrangement.spacedBy(LogreTheme.spacing.s)) {
        Sign(R.drawable.ic_error, tint = error)
        Text(stringResource(R.string.logged_by_several), color = error, fontWeight = FontWeight.Bold)
    }
    ButtonRow {
        Answer(card, stringResource(R.string.same_meal), Resolution.Answer.SAME)
        Answer(card, stringResource(R.string.fed_twice), Resolution.Answer.TWICE)
    }
}

@Composable
private fun Answer(
    card: CardActions,
    text: String,
    answer: Resolution.Answer,
) {
    val description = card.described(text)
    LogreButton(text, { card.answer(answer) }, Modifier.semantics { contentDescription = description })
}

@Composable
private fun ChangeAnswer(card: CardActions) =
    CardTextButtons { MealButton(card, stringResource(R.string.change_answer)) { card.answer(null) } }

@Composable
private fun Log(
    entry: MealEntry,
    card: CardActions,
) = Column {
    LogLabel(card.state, entry)
    FoodLines(entry.foods, MaterialTheme.colorScheme.onSurfaceVariant)
    CardTextButtons { LogButtons(card, entry, isOneOfSeveral = true) }
}

@Composable
private fun Others(
    others: List<MealEntry>,
    card: CardActions,
) {
    for (entry in others) {
        key(entry.key) {
            Column {
                val text =
                    if (entry.state == MealEntry.State.GIVEN) {
                        stringResource(R.string.counted_as_same, asLogged(card.state, entry))
                    } else {
                        stringResource(R.string.also_skipped, person(card.state, entry.doneBy))
                    }
                Text(text)
                CardTextButtons { LogButtons(card, entry, isOneOfSeveral = true) }
            }
        }
    }
}

@Composable
private fun Undone(
    entry: MealEntry,
    card: CardActions,
) = Column {
    Small(stringResource(R.string.undone_log, whatHappened(card.state, entry)))
    val restore = stringResource(R.string.restore)
    val description = stringResource(R.string.label_and_value, restore, whatHappened(card.state, entry))
    CardTextButtons { MealButton(card, restore, card.described(description)) { card.restore(entry) } }
}
