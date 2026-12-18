package com.aether.feature.stories.creator

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aether.core.media.camera.AetherCameraScreen
import com.aether.core.media.camera.CameraCaptureEngine
import com.aether.core.media.editor.PhotoEditorRenderer
import com.aether.core.media.editor.PhotoEditorScreen
import com.aether.core.media.thumbnail.ThumbnailLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/** Route-scoped CameraX engine and overlay renderer, so they survive recomposition and die with the studio. */
@HiltViewModel
class StudioMediaViewModel @Inject constructor(
    val engine: CameraCaptureEngine,
    val thumbnails: ThumbnailLoader,
    val renderer: PhotoEditorRenderer,
) : ViewModel()

private enum class StudioOverlay { None, Camera, Editor }

@Composable
fun StoryCreatorRoute(onClose: () -> Unit, viewModel: StoryCreatorViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val currentOnClose by rememberUpdatedState(onClose)
    LaunchedEffect(viewModel) { viewModel.posted.collect { currentOnClose() } }
    var overlay by rememberSaveable { mutableStateOf(StudioOverlay.None) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            viewModel.onPhotoChosen(uri.toString())
            overlay = StudioOverlay.Editor
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) overlay = StudioOverlay.Camera else viewModel.onCameraDenied()
    }
    val actions = remember(viewModel) {
        StoryCreatorActions(
            onClose = { currentOnClose() },
            onMode = viewModel::onMode,
            onText = viewModel::onText,
            onFont = viewModel::onFont,
            onGradient = viewModel::onGradient,
            onPickPhoto = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onTakePhoto = {
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                if (granted) overlay = StudioOverlay.Camera else permission.launch(Manifest.permission.CAMERA)
            },
            onEditPhoto = { overlay = StudioOverlay.Editor },
            onRemovePhoto = viewModel::onRemovePhoto,
            onChooseAudience = viewModel::onChooseAudience,
            onAudience = viewModel::onAudience,
            onEditList = viewModel::onEditList,
            onToggleMember = viewModel::onToggleMember,
            onSaveList = viewModel::onSaveList,
            onCancelList = viewModel::onCancelList,
            onDismissError = viewModel::onDismissError,
            onPost = viewModel::onPost,
        )
    }
    val photo = state.photo
    when {
        overlay == StudioOverlay.Camera -> {
            val media: StudioMediaViewModel = hiltViewModel()
            BackHandler { overlay = StudioOverlay.None }
            AetherCameraScreen(
                engine = media.engine,
                thumbnails = media.thumbnails,
                onSend = { shots ->
                    val shot = shots.firstOrNull { !it.isVideo }
                    if (shot != null) {
                        viewModel.onPhotoChosen(shot.uri.toString())
                        overlay = StudioOverlay.Editor
                    } else {
                        viewModel.onVideoRejected()
                        overlay = StudioOverlay.None
                    }
                },
                onClose = { overlay = StudioOverlay.None },
            )
        }
        overlay == StudioOverlay.Editor && photo != null -> {
            val media: StudioMediaViewModel = hiltViewModel()
            BackHandler { overlay = StudioOverlay.None }
            PhotoEditorScreen(
                source = photo.sourceUri.toUri(),
                renderer = media.renderer,
                onDone = { document ->
                    viewModel.onEdited(document)
                    overlay = StudioOverlay.None
                },
                onCancel = { overlay = StudioOverlay.None },
            )
        }
        else -> StoryCreatorScreen(state, actions)
    }
}
