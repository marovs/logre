package logre.app.household

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import logre.app.R
import logre.app.data.NewInvite
import logre.app.today.Small
import logre.app.ui.day
import logre.app.ui.time
import logre.domain.household.InviteCode
import logre.domain.household.qrCode
import java.time.ZoneId
import kotlin.math.floor

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InviteCard(
    invite: NewInvite,
    zone: ZoneId,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val until = invite.expiresAt.atZone(zone)
    HiddenAmongRecentApps()
    Text(stringResource(R.string.invite_warning))
    Text(
        invite.code.grouped,
        style = MaterialTheme.typography.headlineSmall,
        fontFamily = FontFamily.Monospace,
    )
    QrCode(invite.code)
    Text(stringResource(R.string.invite_how))
    Text(stringResource(R.string.invite_has_household))
    Small(stringResource(R.string.invite_until, day(until.toLocalDate()), time(until.toLocalTime())))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { context.copy(invite.code) }) { Text(stringResource(R.string.copy_code)) }
        TextButton(onClick = onClose) { Text(stringResource(R.string.hide_code)) }
    }
}

/** Dark on white also when the app is dark, with the empty edge that readers need. */
@Composable
private fun QrCode(code: InviteCode) {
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

/** Only when asked to, and marked as secret so that Android doesn't show it. */
private fun Context.copy(code: InviteCode) {
    val clip = ClipData.newPlainText(getString(R.string.invite_code), code.grouped)
    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

/** For screens with an invite code. */
@Composable
internal fun HiddenAmongRecentApps() {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity) {
        activity.setRecentsScreenshotEnabled(false)
        onDispose { activity.setRecentsScreenshotEnabled(true) }
    }
}
