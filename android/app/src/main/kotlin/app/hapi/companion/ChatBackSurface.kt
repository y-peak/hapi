package app.hapi.companion

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable

/**
 * Register before the inner NavHost and voice controls so they retain priority.
 * Leave the edge affordance to Android. Do not preview the inbox or transform
 * the thread while the user is holding (or cancelling) either back gesture.
 */
@Composable
internal fun ChatBackSurface(enabled: Boolean, onBack: () -> Unit, content: @Composable () -> Unit) {
    BackHandler(enabled = enabled, onBack = onBack)
    content()
}
