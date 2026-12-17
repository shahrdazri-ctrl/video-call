package com.aether.feature.groups.invite

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.core.designsystem.scaffold.AetherScaffold
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.sync.groups.JoinState
import com.aether.feature.groups.R
import com.aether.feature.groups.common.GroupsTopBar
import com.aether.feature.groups.common.PrimaryPillButton

@Composable
fun JoinGroupRoute(onBack: () -> Unit, onOpenGroup: (String) -> Unit, viewModel: JoinGroupViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(context.getString(it))
            viewModel.onMessageShown()
        }
    }
    JoinGroupScreen(state, onBack, onRequest = viewModel::onRequestJoin, onOpenGroup = onOpenGroup, snackbar = snackbar)
}

/** Phase 112 — asking to join from a link or QR code; turns into "Open group" once an admin admitted us. */
@Composable
fun JoinGroupScreen(
    state: JoinGroupUiState,
    onBack: () -> Unit,
    onRequest: () -> Unit,
    onOpenGroup: (String) -> Unit,
    snackbar: SnackbarHostState,
) {
    val colors = AetherTheme.colors
    AetherScaffold(
        topBar = { GroupsTopBar(title = stringResource(R.string.groups_join_title), onBack = onBack) },
        overlay = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(Icons.Rounded.GroupAdd, contentDescription = null, tint = colors.accent)
            Spacer(Modifier.height(16.dp))
            val body = when {
                !state.valid -> R.string.groups_join_invalid
                state.joinState == JoinState.REQUESTED -> R.string.groups_join_requested
                else -> R.string.groups_join_body
            }
            Text(stringResource(body), style = AetherTheme.typography.body, color = colors.ink, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            val groupId = state.groupId
            when {
                !state.valid || groupId == null -> Unit
                state.joinState == JoinState.JOINED -> PrimaryPillButton(
                    stringResource(R.string.groups_join_open),
                    onClick = { onOpenGroup(groupId) },
                    modifier = Modifier.testTag(InviteTags.JOIN),
                )
                state.joinState == JoinState.IDLE -> PrimaryPillButton(
                    stringResource(R.string.groups_join_request),
                    onClick = onRequest,
                    busy = state.working,
                    modifier = Modifier.testTag(InviteTags.JOIN),
                )
                else -> Unit
            }
        }
    }
}
