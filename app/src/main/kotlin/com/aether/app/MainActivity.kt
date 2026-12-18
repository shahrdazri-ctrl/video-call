package com.aether.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.app.navigation.AetherNavHost
import com.aether.app.navigation.DeepLinkRequest
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.designsystem.theme.prefs.ThemePreferencesRepository
import com.aether.core.webrtc.notification.CallIntents
import com.aether.core.webrtc.notification.LockScreenCallWindow
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var themePreferences: ThemePreferencesRepository

    private val startup: StartupViewModel by viewModels()
    private val deepLink = MutableStateFlow<DeepLinkRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        splash.setKeepOnScreenCondition { startup.route.value == StartRoute.Pending }
        if (savedInstanceState == null) handle(intent)
        setContent {
            AetherTheme(repository = themePreferences) {
                val route by startup.route.collectAsStateWithLifecycle()
                val link by deepLink.collectAsStateWithLifecycle()
                // Test tags double as UiAutomator resource ids, so the macrobenchmarks (phases 181-183) can find lists.
                Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                    when (val current = route) {
                        StartRoute.Pending -> Unit
                        StartRoute.SecureStorageUnavailable -> SecureStorageUnavailable(onRetry = startup::retry)
                        is StartRoute.Graph -> AetherNavHost(start = current.start, deepLink = link)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val destination = destinationOf(intent) ?: return
        if (destination is AetherDestination.ActiveCall) LockScreenCallWindow.apply(this)
        deepLink.value = DeepLinkRequest(destination, System.nanoTime())
    }

    companion object {
        const val ACTION_OPEN_CHAT = "com.aether.action.OPEN_CHAT"
        const val EXTRA_CHAT_ID = "com.aether.extra.CHAT_ID"
        private val CALL_ACTIONS = setOf(CallIntents.ACTION_SHOW_INCOMING, CallIntents.ACTION_ANSWER, CallIntents.ACTION_SHOW_ONGOING)

        /** Maps launcher, notification and call intents onto typed destinations. */
        fun destinationOf(intent: Intent?): AetherDestination? = when (intent?.action) {
            in CALL_ACTIONS -> intent?.getStringExtra(CallIntents.EXTRA_CALL_ID)?.let(AetherDestination::ActiveCall)
            ACTION_OPEN_CHAT -> intent?.getStringExtra(EXTRA_CHAT_ID)?.let { AetherDestination.Chat(it) }
            else -> null
        }
    }
}

@Composable
private fun SecureStorageUnavailable(onRetry: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.secure_storage_unavailable_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.secure_storage_unavailable_body), style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onRetry) { Text(stringResource(R.string.secure_storage_retry)) }
        }
    }
}
