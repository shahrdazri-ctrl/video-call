package com.aether.app.platform.share

import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.core.content.IntentCompat
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** One shared stream: a content (or file) [uri] and the MIME type the sender declared or the resolver reported. */
@Immutable
data class SharedItem(val uri: String, val mimeType: String?) {
    val isImage: Boolean get() = mimeType?.startsWith("image/") == true && mimeType != "image/gif"
    val isVideo: Boolean get() = mimeType?.startsWith("video/") == true
}

/**
 * What another app (system share sheet, Direct Share target) or the in-app camera handed to Aether: optional text and
 * up to [MAX_ITEMS] streams. It is delivered to exactly one conversation the user confirms.
 */
@Immutable
data class SharedContent(val text: String?, val items: ImmutableList<SharedItem> = persistentListOf()) {
    val isEmpty: Boolean get() = text.isNullOrBlank() && items.isEmpty()

    companion object {
        const val MAX_ITEMS = 30
        const val MAX_TEXT = 65_536

        /** Normalises the raw extras of an ACTION_SEND / ACTION_SEND_MULTIPLE intent (pure, unit-tested). */
        fun of(text: CharSequence?, subject: CharSequence?, streams: List<Pair<String, String?>>, declaredType: String?): SharedContent? {
            val body = listOfNotNull(subject?.toString()?.trim(), text?.toString()?.trim())
                .filter { it.isNotEmpty() }
                .distinct()
                .joinToString("\n")
                .take(MAX_TEXT)
                .ifEmpty { null }
            val items = streams.asSequence()
                .filter { (uri, _) -> uri.startsWith("content://") }
                .distinctBy { it.first }
                .take(MAX_ITEMS)
                .map { (uri, type) -> SharedItem(uri, type ?: declaredType?.takeUnless { it.endsWith("/*") }) }
                .toImmutableList()
            return SharedContent(body, items).takeUnless { it.isEmpty }
        }

        /** Reads an incoming share; resolves each stream's real MIME type through [typeOf]. */
        fun fromIntent(intent: Intent, typeOf: (Uri) -> String?): SharedContent? {
            val streams = when (intent.action) {
                Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
                Intent.ACTION_SEND_MULTIPLE ->
                    IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                else -> return null
            }
            return of(
                text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT),
                subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT),
                streams = streams.map { it.toString() to runCatching { typeOf(it) }.getOrNull() },
                declaredType = intent.type,
            )
        }
    }
}
