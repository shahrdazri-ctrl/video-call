package com.aether.feature.chat.info

import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.toRoute
import coil3.compose.AsyncImage
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.navigation.AetherDestination
import com.aether.core.common.persianDigits
import com.aether.core.common.time.Clock
import com.aether.core.database.entity.AttachmentEntity
import com.aether.core.database.model.TransferState
import com.aether.core.designsystem.theme.AetherTheme
import com.aether.core.media.document.DocumentInfo
import com.aether.core.media.document.DocumentKind
import com.aether.core.media.document.DocumentPreview
import com.aether.core.media.transfer.download.MediaDownloadScheduler
import com.aether.core.sync.chat.MessageRepository
import com.aether.feature.chat.R
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.transformLatest

/** Keep changing chunk counters, thumbnails and private media keys out of the pager's UI state. */
@Immutable
internal data class ViewerAttachment(
    val id: Ulid,
    val localPath: String?,
    val mimeType: String,
    val fileName: String?,
    val sizeBytes: Long,
    val transferState: TransferState,
    val downloadable: Boolean,
)

private fun AttachmentEntity.forViewer() = ViewerAttachment(
    id, localPath, mimeType, fileName, sizeBytes, transferState, remoteId != null && transferState != TransferState.EXPIRED,
)

@HiltViewModel
class MediaViewerViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    messages: MessageRepository,
    clock: Clock,
    val dispatchers: AetherDispatchers,
    val downloads: MediaDownloadScheduler,
) : ViewModel() {
    val args = savedStateHandle.toRoute<AetherDestination.MediaViewer>()

    // Re-check visibility on every database update and close expired media even before the cleanup job runs.
    @OptIn(ExperimentalCoroutinesApi::class)
    internal val media = messages.observeMessage(Ulid.parse(args.messageId)).transformLatest { row ->
        if (row == null) {
            emit(emptyList<ViewerAttachment>())
            return@transformLatest
        }
        val m = row.message
        val lifetime = m.expiresAt?.toEpochMilli()?.minus(clock.nowMillis())
        val expired = lifetime != null && lifetime <= 0
        if (m.chatId.toString() != args.chatId || m.isViewOnce || m.isRevoked || expired) {
            emit(emptyList<ViewerAttachment>())
        } else {
            emit(row.attachments.sortedBy { it.position }.map { it.forViewer() })
            if (lifetime != null) {
                delay(lifetime)
                emit(emptyList())
            }
        }
    }
}

@Composable
internal fun MediaViewerRoute(onBack: () -> Unit) {
    val model: MediaViewerViewModel = hiltViewModel()
    val media by model.media.collectAsStateWithLifecycle(initialValue = null)
    val files = media.orEmpty()
    Box(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding(), contentAlignment = Alignment.Center) {
        when {
            media == null -> CircularProgressIndicator()
            files.isEmpty() -> Unavailable()
            else -> {
                val pager = rememberPagerState(initialPage = model.args.position.coerceIn(files.indices)) { files.size }
                HorizontalPager(pager, Modifier.fillMaxSize(), key = { files[it].id.toString() }) { index ->
                    Box(Modifier.fillMaxSize().padding(vertical = 52.dp), contentAlignment = Alignment.Center) {
                        MediaPage(files[index], model, index == pager.settledPage)
                    }
                }
                if (files.size > 1) {
                    Text(
                        "${pager.currentPage + 1} / ${files.size}".persianDigits(),
                        Modifier.align(Alignment.BottomCenter).padding(12.dp),
                        color = Color.White,
                    )
                }
            }
        }
        IconButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart)) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.chat_back), tint = Color.White)
        }
    }
}

@Composable
private fun MediaPage(item: ViewerAttachment, model: MediaViewerViewModel, active: Boolean) {
    val path = item.localPath
    when {
        path == null && item.transferState == TransferState.DOWNLOADING -> CircularProgressIndicator()
        path == null && item.downloadable -> {
            Button(onClick = { model.downloads.enqueue(item.id) }) { Text(stringResource(R.string.chat_media_receive)) }
        }
        path == null -> Unavailable()
        item.mimeType.startsWith("image/") -> ZoomableImage(path)
        item.mimeType.startsWith("video/") -> if (active) LocalVideo(path)
        else -> {
            val name = item.fileName.orEmpty()
            val info = DocumentInfo(name, item.mimeType, item.sizeBytes, DocumentKind.classify(name, item.mimeType))
            Column(Modifier.fillMaxSize().background(AetherTheme.colors.canvas)) {
                DocumentPreview(File(path), info, model.dispatchers, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun Unavailable() {
    Text(stringResource(R.string.chat_media_unavailable), color = Color.White)
}

@Composable
private fun LocalVideo(path: String) {
    var failed by remember(path) { mutableStateOf(false) }
    if (failed) {
        Unavailable()
        return
    }
    AndroidView(
        factory = { context ->
            VideoView(context).apply {
                setMediaController(MediaController(context))
                setOnErrorListener { _, _, _ -> failed = true; true }
                setVideoPath(path)
                start()
            }
        },
        onRelease = { it.stopPlayback() },
    )
}

@Composable
private fun ZoomableImage(path: String) {
    var scale by remember(path) { mutableFloatStateOf(1f) }
    var offset by remember(path) { mutableStateOf(Offset.Zero) }
    var failed by remember(path) { mutableStateOf(false) }
    if (failed) {
        Unavailable()
        return
    }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 4f)
        val x = viewport.width * (scale - 1) / 2
        val y = viewport.height * (scale - 1) / 2
        offset = Offset((offset.x + pan.x).coerceIn(-x, x), (offset.y + pan.y).coerceIn(-y, y))
    }
    AsyncImage(
        model = File(path),
        contentDescription = stringResource(R.string.chat_info_tab_media),
        onError = { failed = true },
        modifier = Modifier.fillMaxSize().onSizeChanged { viewport = it }
            .transformable(transform, canPan = { scale > 1f }).graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
    )
}
