package com.aether.app.net

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.app.R
import com.aether.core.designsystem.scaffold.AetherScaffold
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.network.nqe.NetworkProfile
import com.aether.core.network.nqe.NetworkQualityEstimator
import dagger.hilt.android.lifecycle.HiltViewModel
import java.text.NumberFormat
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class NetworkStatusViewModel @Inject constructor(estimator: NetworkQualityEstimator) : ViewModel() {
    val profile = estimator.profile
    val metrics = estimator.metrics
}

@Composable
internal fun NetworkStatusRoute(onBack: () -> Unit) {
    val model: NetworkStatusViewModel = hiltViewModel()
    val profile by model.profile.collectAsStateWithLifecycle()
    val metrics by model.metrics.collectAsStateWithLifecycle()
    val colors = AetherTheme.colors
    val missing = stringResource(R.string.net_unmeasured)
    val locale = Locale.forLanguageTag("fa-IR")
    val number = NumberFormat.getIntegerInstance(locale)
    AetherScaffold(topBar = {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.picker_back), tint = colors.ink)
            }
            Text(stringResource(R.string.network_status), color = colors.ink, style = MaterialTheme.typography.titleLarge)
        }
    }) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp).fillMaxWidth()
                .background(colors.surfaceElevated, RoundedCornerShape(24.dp)).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val label = when (profile) {
                NetworkProfile.OFFLINE -> R.string.net_offline
                NetworkProfile.SURVIVAL_2G -> R.string.net_voice
                NetworkProfile.CONSTRAINED_3G -> R.string.net_limited
                NetworkProfile.STANDARD_4G -> R.string.net_standard
                NetworkProfile.UNLIMITED_WIFI -> R.string.net_fast
            }
            Text(stringResource(label), color = colors.accent, style = MaterialTheme.typography.headlineMedium)
            Reading(R.string.net_estimate, metrics.throughputKbps?.let { stringResource(R.string.net_kbps, number.format(it)) } ?: missing)
            Reading(R.string.net_delay, metrics.rttMillis?.let { stringResource(R.string.net_ms, number.format(it)) } ?: missing)
            Reading(R.string.net_loss, metrics.lossRatio?.let { NumberFormat.getPercentInstance(locale).format(it) } ?: missing)
        }
    }
}

@Composable
private fun Reading(label: Int, value: String) {
    Column {
        Text(stringResource(label), color = AetherTheme.colors.inkSecondary, style = MaterialTheme.typography.labelLarge)
        Text(value, color = AetherTheme.colors.ink, style = MaterialTheme.typography.titleMedium)
    }
}
