package logre.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import logre.domain.dog.Dog

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DogChips(
    dogs: List<Dog>,
    shownId: String,
    onSelect: (String) -> Unit,
) {
    if (dogs.size > 1) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (dog in dogs) FilterChip(dog.id == shownId, { onSelect(dog.id) }, { Text(dog.name) })
        }
    }
}
