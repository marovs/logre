package logre.app.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import logre.app.R
import logre.domain.dog.Draft
import logre.domain.dog.differsFrom
import java.io.Serializable
import kotlin.reflect.KProperty

/** [shown] is what was in the form when it was opened. Kept together, so that both come back or neither does. */
internal data class Typing<T : Draft>(
    val shown: T,
    val now: T,
) : Serializable

/** What is typed in a form. Use it with `by`. */
internal class Typed<T : Draft>(
    private val state: MutableState<Typing<T>>,
) {
    val isChanged: Boolean get() = isChangedAs { it }

    /** For a form that hides some of what was typed. */
    fun isChangedAs(seen: (T) -> T): Boolean = state.value.run { seen(now).differsFrom(seen(shown)) }

    operator fun getValue(
        thisRef: Any?,
        property: KProperty<*>,
    ): T = state.value.now

    operator fun setValue(
        thisRef: Any?,
        property: KProperty<*>,
        value: T,
    ) {
        state.value = state.value.copy(now = value)
    }
}

/** Survives that Android ends the app, like [rememberSaved]. */
@Composable
internal inline fun <reified T : Draft> rememberTyped(crossinline shown: () -> T): Typed<T> =
    Typed(rememberSaved { shown().let { Typing(it, it) } })

/**
 * Around every form and dialog where something is typed. Every way out must go through the `leave` that [form] gets,
 * which asks first when [isChanged]. [meanwhile] says what somebody else has changed, which the question would hide.
 */
@Composable
internal fun AsksBeforeLeaving(
    isChanged: () -> Boolean,
    onLeave: () -> Unit,
    question: @Composable () -> Modifier = { Modifier },
    meanwhile: @Composable ColumnScope.() -> Unit = {},
    form: @Composable (leave: () -> Unit) -> Unit,
) {
    var isAsking by rememberSaveable { mutableStateOf(false) }
    form { if (isChanged()) isAsking = true else onLeave() }
    if (isAsking) {
        LogreDialog(
            title = stringResource(R.string.discard_question),
            onClose = { isAsking = false },
            confirm = {
                DialogButton(
                    stringResource(R.string.discard),
                    onClick = {
                        isAsking = false
                        onLeave()
                    },
                )
            },
            modifier = question(),
            dismiss = { DialogButton(stringResource(R.string.keep_editing), onClick = { isAsking = false }) },
            content = meanwhile,
        )
    }
}
