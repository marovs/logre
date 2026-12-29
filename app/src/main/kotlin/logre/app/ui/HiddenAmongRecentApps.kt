package logre.app.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

/** For screens with an invite code. */
@Composable
internal fun HiddenAmongRecentApps() {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity) {
        activity.setRecentsScreenshotEnabled(false)
        onDispose { activity.setRecentsScreenshotEnabled(true) }
    }
}
