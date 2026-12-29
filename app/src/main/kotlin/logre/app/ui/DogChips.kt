package logre.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import logre.domain.dog.Dog

@Composable
internal fun DogChips(
    dogs: List<Dog>,
    shownId: String,
    onSelect: (String) -> Unit,
) {
    if (dogs.size > 1) {
        ChipRow {
            for (dog in dogs) Chip(dog.name, dog.id == shownId, { onSelect(dog.id) })
        }
    }
}
