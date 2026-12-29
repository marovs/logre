package logre.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import logre.app.R
import logre.domain.household.InviteCode
import logre.domain.household.qrCode
import kotlin.math.floor

/** Dark on white also when the app is dark, with the empty edge that readers need. */
@Composable
internal fun QrCode(code: InviteCode) {
    val modules = remember(code) { qrCode(code.grouped) }
    val description = stringResource(R.string.qr_code)
    Canvas(
        Modifier
            .size(200.dp)
            .background(Color.White)
            .padding(28.dp)
            .semantics { contentDescription = description },
    ) {
        val side = floor(size.width / modules.size)
        val edge = floor((size.width - side * modules.size) / 2)
        modules.forEachIndexed { row, columns ->
            columns.forEachIndexed { column, isDark ->
                if (isDark) drawRect(Color.Black, Offset(edge + column * side, edge + row * side), Size(side, side))
            }
        }
    }
}
