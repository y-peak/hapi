package app.hapi.companion

import app.hapi.companion.feature.monitor.MonitorHost

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import app.hapi.companion.feature.home.UpdateHost
import app.hapi.companion.feature.home.UpdateNotice
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.core.view.WindowCompat
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.hapi.companion.di.AppGraph
import app.hapi.companion.di.LocalAppGraph
import app.hapi.companion.fcm.PushNotifications
import app.hapi.companion.fcm.TaskSyncService
import app.hapi.companion.fcm.taskWatchPlan
import app.hapi.companion.feature.settings.ThemeMode
import app.hapi.companion.feature.settings.ThemeSettings
import app.hapi.companion.feature.share.parseSharedIntent
import app.hapi.companion.push.PushBinding
import app.hapi.companion.ui.markdown.CodeWrapState
import app.hapi.companion.ui.markdown.LocalCodeWrap
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.companion.ui.theme.LocalDaylight
import app.hapi.companion.ui.theme.isNight
import app.hapi.companion.ui.theme.rememberDaylight
import app.hapi.protocol.pairing.BindLink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Single-activity entry point (`launchMode="singleTask"`). Hosts the
 * Navigation Compose graph under the persisted theme choice
 * ([AppGraph.themePrefs], B-M4e) and feeds two intent routes — cold start and
 * [onNewIntent] — into [AppGraph] flows the navigation layer consumes:
 *
 *  - `hapicompanion://bind?hub=…&code=…` pairing deep links (parsing stays in
 *    [BindLink]) → [AppGraph.pendingBindLink];
 *  - the **internal** notification-tap route ([PushNotifications.ACTION_OPEN_SESSION]
 *    + session-id extra, B-M4a — explicit intent, deliberately no public URI)
 *    → [AppGraph.pendingOpenSessionId].
 */
// AppCompatActivity (not ComponentActivity) since B-M5a: the appcompat base
// class is what applies AppCompatDelegate.setApplicationLocales on API < 33
// (per-app language switching); on API 33+ the framework handles it.
class MainActivity : AppCompatActivity() {

    private val appGraph: AppGraph get() = (application as HapiApp).appGraph

    private val notificationGranted = MutableStateFlow(false)
    private val notificationPermissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (it) notificationGranted.value = true
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TaskSwitchTrace.record(if (savedInstanceState == null) "创建窗口" else "重建窗口")
        lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> TaskSwitchTrace.record("可见")
                Lifecycle.Event.ON_RESUME -> TaskSwitchTrace.record("回到前台")
                Lifecycle.Event.ON_PAUSE -> TaskSwitchTrace.record("暂停")
                Lifecycle.Event.ON_STOP -> TaskSwitchTrace.record("进入后台")
                Lifecycle.Event.ON_DESTROY -> TaskSwitchTrace.record("关闭窗口")
                else -> Unit
            }
        })
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 30) {
            // Compose's imePadding is the single keyboard-inset owner. With the
            // default adjust mode, the AppCompat subdecor ALSO resizes the
            // window for the IME (device-observed: a keyboard-sized gap above
            // the keyboard). ADJUST_NOTHING kills the legacy resize; IME
            // insets are always delivered on 30+ regardless of soft-input
            // mode. On 26–29 the ime() backport requires adjustResize, so
            // those keep the default (and tolerate the legacy behavior).
            @Suppress("DEPRECATION")
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        }
        if (shouldRouteLaunch(intent.flags, savedInstanceState != null)) {
            // Only a fresh launch consumes the launching intent — after a
            // config change / process restore the same (already-consumed)
            // intent is redelivered and must not resurrect the confirm card
            // (or re-trigger a notification navigation).
            handleBindIntent(intent)
            handleOpenSessionIntent(intent)
            handleShareIntent(intent)
        }
        val app = application as HapiApp
        val intro = app.firstWindow && android.animation.ValueAnimator.areAnimatorsEnabled()
        app.firstWindow = false
        setContent {
            CompositionLocalProvider(LocalDaylight provides rememberDaylight()) {
                // Local time is available even before the first DataStore emission.
                val theme by appGraph.themePrefs.settings.collectAsState(initial = ThemeSettings())
                val codeWrap by appGraph.codeWrapPrefs.wrap.collectAsState(initial = false)
                val scope = rememberCoroutineScope()
                val natural = theme.mode == ThemeMode.NATURAL
                val dark = when (theme.mode) {
                    ThemeMode.NATURAL -> LocalDaylight.current.isNight
                    ThemeMode.SYSTEM -> isSystemInDarkTheme()
                    ThemeMode.LIGHT -> false
                    ThemeMode.DARK, ThemeMode.OLED -> true
                }
                SideEffect {
                    val bars = WindowCompat.getInsetsController(window, window.decorView)
                    bars.isAppearanceLightStatusBars = !dark
                    bars.isAppearanceLightNavigationBars = !dark
                }
                HapiTheme(
                    darkTheme = dark,
                    natural = natural,
                    dynamicColor = theme.dynamicColor,
                    oled = theme.mode == ThemeMode.OLED,
                    preset = theme.preset,
                ) {
                    CompositionLocalProvider(
                        LocalAppGraph provides appGraph,
                        // The DataStore flow re-emits after every write, so all
                        // code blocks recompose together (web same-tab broadcast).
                        LocalCodeWrap provides CodeWrapState(codeWrap) { enabled ->
                            scope.launch { appGraph.codeWrapPrefs.setWrap(enabled) }
                        },
                    ) {
                        val hub by appGraph.activeHubGraph.collectAsState()
                        PeakLaunch(intro) {
                            UpdateHost(hub?.session?.api) {
                                MonitorHost(hub) { HapiNavigation() }
                            }
                        }
                    }
                }
            }
        }
        maybeRequestNotificationPermission()
        if (!PushBinding.isAvailable(this)) lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                appGraph.activeHubGraph.collectLatest { hub ->
                    hub ?: return@collectLatest
                    hub.sessionStore.hasLiveList.first { it }
                    hub.sessionStore.sessions.map(::taskWatchPlan).distinctUntilChanged()
                        .combine(notificationGranted) { plan, _ -> plan }
                        .collectLatest watch@{ plan ->
                            if (!TaskSyncService.enabled(applicationContext)) return@watch
                            if (plan.immediate.isNotEmpty()) {
                                TaskSyncService.watch(applicationContext, hub, plan.immediate)
                            }
                            val confirmed = plan.confirmedQuestions(hub.session.api::peakQuestions)
                            if (confirmed.isNotEmpty()) TaskSyncService.watch(applicationContext, hub, confirmed)
                        }
                }
            }
        }
    }

    override fun onUserLeaveHint() {
        TaskSwitchTrace.record("用户离开窗口")
        super.onUserLeaveHint()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        TaskSwitchTrace.record(if (hasFocus) "获得焦点" else "失去焦点")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!shouldRouteLaunch(intent.flags, restored = false)) {
            TaskSwitchTrace.record("从最近任务返回")
            return
        }
        handleBindIntent(intent)
        handleOpenSessionIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        val input = intent?.let(::parseSharedIntent) ?: return
        appGraph.receiveShare(input)
        // The inbox owns the handoff now. Do not replay external extras if
        // Android later recreates this activity from its current Intent.
        setIntent(Intent(intent).apply {
            removeExtra(Intent.EXTRA_STREAM)
            removeExtra(Intent.EXTRA_TEXT)
            removeExtra(Intent.EXTRA_HTML_TEXT)
            clipData = null
        })
    }

    private fun handleBindIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val data = intent.data ?: return
        val link = BindLink.parse(data.toString())
        if (link != null) {
            appGraph.pendingBindLink.value = link
        } else if (BindLink.SCHEME.equals(data.scheme, ignoreCase = true)) {
            // Ours but malformed (truncated QR, mangled copy/paste).
            appGraph.pairingNotice.value = getString(R.string.pairing_invalid_link)
        }
    }

    /** Notification tap: stash the target session for `HapiNavigation`. */
    private fun handleOpenSessionIntent(intent: Intent?) {
        if (intent?.action == UpdateNotice.ACTION) {
            UpdateNotice.tapped = true
            return
        }
        if (intent?.action != PushNotifications.ACTION_OPEN_SESSION) return
        val sessionId = intent.getStringExtra(PushNotifications.EXTRA_SESSION_ID) ?: return
        appGraph.pendingOpenSessionId.value = sessionId
    }

    /** Both local task notifications and FCM need the runtime permission. */
    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        lifecycleScope.launch {
            appGraph.hubRegistry.state.first { it.hubs.isNotEmpty() }
            val prefs = getSharedPreferences("peak", MODE_PRIVATE)
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                !prefs.getBoolean("notificationsAsked", false)) {
                prefs.edit().putBoolean("notificationsAsked", true).apply()
                notificationPermissionRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
