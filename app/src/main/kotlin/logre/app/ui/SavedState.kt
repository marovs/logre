package logre.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable

/** When this version of the app was installed. Set before anything is saved or restored. */
internal var installedAt = 0L

/** As bytes, because Android stops the app if it saved an object itself and an update has changed the class. */
internal fun pack(value: Serializable): ByteArray {
    val bytes = ByteArrayOutputStream()
    ObjectOutputStream(bytes).use {
        it.writeLong(installedAt)
        it.writeObject(value)
    }
    return bytes.toByteArray()
}

/** Null when another version of the app wrote the bytes, also if the classes look the same. The form is then closed. */
internal inline fun <reified T : Serializable> unpack(saved: Any?): T? =
    runCatching {
        ObjectInputStream(ByteArrayInputStream(saved as ByteArray)).use {
            if (it.readLong() == installedAt) it.readObject() as T else null
        }
    }.getOrNull()

/** Survives that Android ends the app in the background, but may be lost when the app is updated. */
internal class SavedValue<T : Serializable>(
    private val handle: SavedStateHandle,
    private val key: String,
    initial: T?,
) {
    private val current = MutableStateFlow(initial)
    val flow: StateFlow<T?> = current.asStateFlow()
    var value: T?
        get() = current.value
        set(value) {
            handle[key] = value?.let(::pack)
            current.value = value
        }
}

internal inline fun <reified T : Serializable> SavedStateHandle.savedValue(key: String): SavedValue<T> =
    SavedValue(this, key, unpack<T>(get<Any>(key)))

/** Use it instead of [rememberSaveable] for everything but text, numbers and yes or no. */
@Composable
internal inline fun <reified T : Serializable> rememberSaved(crossinline initial: () -> T): MutableState<T> =
    rememberSaveable(
        saver = Saver(save = { pack(it.value) }, restore = { saved -> unpack<T>(saved)?.let { mutableStateOf(it) } }),
    ) { mutableStateOf(initial()) }
