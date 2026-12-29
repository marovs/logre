package logre.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import logre.app.R
import logre.domain.dog.ChangedBy
import logre.domain.dog.DogRecord
import java.time.LocalDate

/** The parameters it shares with [AsksBeforeLeaving] are explained there. */
@Composable
internal fun Form(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    isChanged: () -> Boolean = { false },
    question: @Composable () -> Modifier = { Modifier },
    meanwhile: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) = AsksBeforeLeaving(isChanged, onClose, question, meanwhile) { leave ->
    BackHandler(onBack = leave)
    Scaffold(modifier, topBar = { TitleBar(title, leave) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/** As above, with [save] at the bottom, and what [FormPage] says at the top. */
@Composable
internal fun Form(
    title: String,
    onClose: () -> Unit,
    save: String,
    onSave: () -> Unit,
    canSave: Boolean,
    mistake: String?,
    obstacle: (@Composable ColumnScope.() -> Unit)?,
    isChanged: () -> Boolean,
    meanwhile: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = AsksBeforeLeaving(isChanged, onClose, meanwhile = meanwhile) { leave ->
    BackHandler(onBack = leave)
    FormPage(
        title,
        save,
        onSave,
        leave,
        isSaveEnabled = canSave,
        mistake = mistake,
        obstacle = obstacle,
        content = content,
    )
}

/** Shown while the dog is being read, and when that fails. */
@Composable
internal fun CannotSaveYet(
    onTryAgain: () -> Unit,
    @StringRes text: Int = R.string.cannot_save_yet,
) {
    Text(stringResource(text))
    LogreButton(stringResource(R.string.try_again), onTryAgain)
}

@Composable
internal fun ChangedMeanwhile(
    value: String,
    by: ChangedBy = ChangedBy.SOMEBODY_ELSE,
) {
    val text =
        when (by) {
            ChangedBy.SOMEBODY_ELSE -> R.string.changed_meanwhile
            ChangedBy.MYSELF -> R.string.changed_by_myself
            ChangedBy.NOBODY -> R.string.earlier_not_saved
        }
    Text(stringResource(text, value), color = MaterialTheme.colorScheme.error)
}

/** What a form shows as "now" comes from here, never from when the form was opened. */
internal class Now(
    val record: DogRecord,
    val today: LocalDate,
)

/** What the day's food is now, and what it becomes. Nothing is said about what can't be calculated. */
@Composable
internal fun Preview(
    now: Now?,
    changed: (DogRecord) -> DogRecord?,
) {
    if (now == null) return
    val new = changed(now.record)?.let { perDay(it, now.today) } ?: return
    val old = perDay(now.record, now.today)
    if (old != null) Text(stringResource(R.string.per_day_before, old))
    Text(stringResource(R.string.per_day_after, new), style = MaterialTheme.typography.titleMedium)
}
