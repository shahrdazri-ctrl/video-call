package com.aether.app.platform

import android.net.Uri
import com.aether.app.notifications.NotificationPolicy
import com.aether.app.platform.camera.CameraViewModel
import com.aether.app.platform.picker.NewChatViewModel
import com.aether.core.database.entity.UserEntity
import com.aether.core.media.camera.CapturedShot
import io.mockk.every
import io.mockk.mockk
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.w3c.dom.Element

class Phase179Test {
    @Test
    fun `stale notifications are those of chats no longer unread`() {
        assertEquals(listOf("b", "d"), NotificationPolicy.dismissCandidates(listOf("a", "b", "b", "d"), setOf("a", "c")))
        assertEquals(emptyList<String>(), NotificationPolicy.dismissCandidates(emptyList(), setOf("a")))
    }

    @Test
    fun `new chat lists contacts, never self or blocked, and filters by name or username`() {
        val now = PlatformFixtures.NOW
        val contacts = listOf(
            UserEntity(id = "1", displayName = "Ada Lovelace", username = "ada", isContact = true, createdAt = now, updatedAt = now),
            UserEntity(id = "2", displayName = "", username = "grace", isContact = true, createdAt = now, updatedAt = now),
            UserEntity(id = "3", displayName = "Me", isSelf = true, createdAt = now, updatedAt = now),
            UserEntity(id = "4", displayName = "Spam", isBlocked = true, createdAt = now, updatedAt = now),
        )
        assertEquals(listOf("Ada Lovelace", "@grace"), NewChatViewModel.filter(contacts, "").map { it.name })
        assertEquals(listOf("2"), NewChatViewModel.filter(contacts, "@gra").map { it.userId })
        assertEquals(listOf("1"), NewChatViewModel.filter(contacts, "love").map { it.userId })
    }

    @Test
    fun `camera captures become a share with photo and video types`() {
        fun uri(path: String) = mockk<Uri> { every { this@mockk.toString() } returns path }
        val shots = listOf(
            CapturedShot(uri("file:///cache/media/scratch/a.jpg"), isVideo = false),
            CapturedShot(uri("file:///cache/media/scratch/b.mp4"), isVideo = true, durationMs = 3_000),
        )
        val content = CameraViewModel.contentOf(shots)
        assertEquals(listOf("image/jpeg", "video/mp4"), content?.items?.map { it.mimeType })
        assertEquals(listOf("file:///cache/media/scratch/a.jpg", "file:///cache/media/scratch/b.mp4"), content?.items?.map { it.uri })
        assertNull(CameraViewModel.contentOf(emptyList()))
    }

    @Test
    fun `static launcher shortcuts target the installed package of each build type`() {
        val main = shortcuts(File("src/main/res/xml/shortcuts.xml"))
        val debug = shortcuts(File("src/debug/res/xml/shortcuts.xml"))
        assertEquals(listOf("new_chat", "camera", "saved_messages"), main.map { it.id })
        assertEquals(main.map { it.id to it.data }, debug.map { it.id to it.data })
        assertTrue(main.all { it.pkg == "com.aether.messenger" })
        assertTrue(debug.all { it.pkg == "com.aether.messenger.debug" })
        assertTrue(main.all { it.cls == "com.aether.app.MainActivity" })
        assertEquals(listOf("aether://new-chat", "aether://camera", "aether://saved"), main.map { it.data })
    }

    private data class Shortcut(val id: String, val pkg: String, val cls: String, val data: String)

    private fun shortcuts(file: File): List<Shortcut> {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }.newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("shortcut")
        return (0 until nodes.length).map { i ->
            val shortcut = nodes.item(i) as Element
            val intent = shortcut.getElementsByTagName("intent").item(0) as Element
            Shortcut(
                shortcut.getAttribute("android:shortcutId"),
                intent.getAttribute("android:targetPackage"),
                intent.getAttribute("android:targetClass"),
                intent.getAttribute("android:data"),
            )
        }
    }
}
