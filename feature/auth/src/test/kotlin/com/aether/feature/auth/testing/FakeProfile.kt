package com.aether.feature.auth.testing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import androidx.compose.ui.graphics.asImageBitmap
import com.aether.feature.auth.profile.AvatarProcessor
import com.aether.feature.auth.profile.AvatarRenderer
import com.aether.feature.auth.profile.CropRect
import com.aether.feature.auth.profile.CropState
import com.aether.feature.auth.profile.ProfileDraft
import com.aether.feature.auth.profile.ProfileRepository
import com.aether.feature.auth.profile.ProfileSetupActions
import com.aether.feature.auth.profile.ProfileSetupUiState
import com.aether.feature.auth.profile.RenderedAvatar
import com.aether.feature.auth.profile.SelfProfile
import com.aether.feature.auth.profile.StudioState
import com.aether.feature.auth.profile.UsernameStatus
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred

class FakeProfileRepository(var profile: SelfProfile? = SelfProfile("", null, null, null)) : ProfileRepository {
    val taken = mutableSetOf("taken_name")
    val checks = mutableListOf<String>()
    val saved = mutableListOf<Pair<ProfileDraft, RenderedAvatar?>>()
    var offline = false
    val saveFailures = ArrayDeque<Exception>()

    override suspend fun current(): SelfProfile? = profile

    override suspend fun isUsernameAvailable(username: String): Boolean {
        checks += username
        if (offline) throw IOException("offline")
        return username !in taken
    }

    override suspend fun save(draft: ProfileDraft, avatar: RenderedAvatar?) {
        saveFailures.removeFirstOrNull()?.let { throw it }
        saved += draft to avatar
    }
}

/** Decodes every URI to [ProfileSamples.photo]; [renderGate] lets a test hold rendering. */
class FakeAvatarProcessor : AvatarProcessor {
    val loaded = mutableListOf<Uri>()
    val rendered = mutableListOf<CropRect>()
    var failLoad: Exception? = null
    var renderGate: CompletableDeferred<Unit>? = null

    override suspend fun load(uri: Uri): Bitmap {
        loaded += uri
        failLoad?.let { throw it }
        return ProfileSamples.photo()
    }

    override suspend fun render(source: Bitmap, rect: CropRect): RenderedAvatar {
        renderGate?.await()
        rendered += rect
        return AvatarRenderer.renderNow(source, rect)
    }
}

object ProfileSamples {
    /** A deterministic 1200 × 800 "photo": diagonal sunset gradient with a sun disc right of centre. */
    fun photo(): Bitmap = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888).apply {
        val canvas = Canvas(this)
        val sky = Paint().apply {
            val stops = intArrayOf(0xFF2B1B5A.toInt(), 0xFFE0607E.toInt(), 0xFFF6B26B.toInt())
            shader = LinearGradient(0f, 0f, 1200f, 800f, stops, null, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, 1200f, 800f, sky)
        canvas.drawCircle(760f, 380f, 180f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFE8A3.toInt() })
    }

    val form = ProfileSetupUiState(
        loading = false,
        displayName = "Ada Lovelace",
        username = "ada",
        usernameStatus = UsernameStatus.Available,
        about = "Poetical science.",
    )

    val empty = ProfileSetupUiState(loading = false)

    val taken = form.copy(username = "taken_name", usernameStatus = UsernameStatus.Taken)

    fun withAvatar(): ProfileSetupUiState {
        val avatar = AvatarRenderer.renderNow(photo(), CropRect(360f, 0f, 800f))
        return form.copy(avatar = avatar.preview.asImageBitmap())
    }

    fun studio(): ProfileSetupUiState {
        val image = photo()
        return form.copy(studio = StudioState(image.asImageBitmap(), CropState(image.width, image.height, zoom = 1.6f, offsetX = -0.2f)))
    }

    fun actions(log: MutableList<String> = mutableListOf()) = ProfileSetupActions(
        onNameChanged = { log += "name:$it" },
        onUsernameChanged = { log += "username:$it" },
        onAboutChanged = { log += "about:$it" },
        onChoosePhoto = { log += "choose" },
        onTakePhoto = { log += "take" },
        onRemovePhoto = { log += "remove" },
        onSave = { log += "save" },
        onCropGesture = { x, y, z -> log += "gesture:$x,$y,$z" },
        onZoomChanged = { log += "zoom" },
        onStudioCancelled = { log += "cancel" },
        onCropConfirmed = { log += "use" },
    )
}
