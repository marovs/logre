package logre.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch
import logre.app.R
import logre.domain.dog.ChangedBy
import logre.domain.dog.DogRecord
import java.time.LocalDate

/**
 * [save] at the bottom, and what stops it at the top, as [FormPage] says. The parameters it shares with
 * [AsksBeforeLeaving] are explained there. [decidesSave] is everything but the typed values that decides what a tap on
 * [save] does. When it changes, a second tap must not reach *Save anyway*.
 */
@Composable
internal fun Form(
    title: String,
    onClose: () -> Unit,
    save: String,
    onSave: () -> Unit,
    decidesSave: Any,
    isChanged: () -> Boolean,
    mistake: String? = null,
    obstacle: (@Composable ColumnScope.() -> Unit)? = null,
    question: @Composable () -> Modifier = { Modifier },
    meanwhile: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) = AsksBeforeLeaving(isChanged, onClose, question, meanwhile) { leave ->
    BackHandler(onBack = leave)
    FormPage(
        title,
        save,
        onSave,
        leave,
        Modifier.ignoresTapsForOthers(decidesSave),
        isSaveEnabled = obstacle == null,
        mistake = mistake,
        obstacle = obstacle,
        content = content,
    )
}

/** A [Form] that is so small that it is a dialog, such as the one for a weight. */
@Composable
internal fun FormDialog(
    title: String,
    onClose: () -> Unit,
    save: String,
    onSave: () -> Unit,
    decidesSave: Any,
    isChanged: () -> Boolean,
    obstacle: (@Composable ColumnScope.() -> Unit)? = null,
    meanwhile: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) = InOwnWindow {
    val mistakes = remember { Mistakes() }
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    LaunchedEffect(obstacle != null) { if (obstacle != null) scroll.scrollTo(0) }
    val onTap: () -> Unit = {
        onSave()
        scope.launch {
            waitUntilDrawn()
            mistakes.showFirst()
        }
    }
    AsksBeforeLeaving(isChanged, onClose, meanwhile = meanwhile) { leave ->
        LogreDialog(
            title,
            leave,
            confirm = { DialogButton(save, onTap, isEnabled = obstacle == null) },
            modifier = Modifier.ignoresTapsForOthers(decidesSave),
            dismiss = { DialogButton(stringResource(R.string.cancel), leave) },
            scroll = scroll,
        ) {
            CompositionLocalProvider(LocalMistakes provides mistakes) {
                obstacle?.invoke(this)
                content()
            }
        }
    }
}

/** Holds what must be read or answered before anything is saved. The form moves here when it [stopsSaving]. */
@Composable
internal fun MayStopSaving(
    stopsSaving: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) = Column(
    Modifier.showsMistake("".takeIf { stopsSaving }),
    Arrangement.spacedBy(LogreTheme.spacing.m),
    content = content,
)

/** For what is wrong with several fields together. It stands with them, is read aloud, and the form moves to it. */
@Composable
internal fun FormMistake(text: String?) {
    if (text == null) return
    Box(Modifier.showsMistake(text).semantics { liveRegion = LiveRegionMode.Polite }) { FormProblem(text) }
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
    by: ChangedBy,
) {
    val text =
        when (by) {
            ChangedBy.SOMEBODY_ELSE -> R.string.changed_meanwhile
            ChangedBy.MYSELF -> R.string.changed_by_myself
            ChangedBy.NOBODY -> R.string.earlier_not_saved
        }
    ChangedMeanwhile(stringResource(text, value))
}

@Composable
internal fun ChangedMeanwhile(text: String) = Text(text, color = MaterialTheme.colorScheme.error)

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
