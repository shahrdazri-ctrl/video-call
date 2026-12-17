package com.aether.feature.chat.emoji

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.feature.chat.R
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.Reader
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Unicode emoji groups, in picker tab order. */
enum class EmojiCategory(@StringRes val label: Int, val representative: String) {
    SMILEYS(R.string.chat_emoji_cat_smileys, "\uD83D\uDE00"),
    PEOPLE(R.string.chat_emoji_cat_people, "\uD83D\uDC4B"),
    NATURE(R.string.chat_emoji_cat_nature, "\uD83D\uDC3B"),
    FOOD(R.string.chat_emoji_cat_food, "\uD83C\uDF54"),
    TRAVEL(R.string.chat_emoji_cat_travel, "\u2708\uFE0F"),
    ACTIVITIES(R.string.chat_emoji_cat_activities, "\u26BD"),
    OBJECTS(R.string.chat_emoji_cat_objects, "\uD83D\uDCA1"),
    SYMBOLS(R.string.chat_emoji_cat_symbols, "\u2764\uFE0F"),
    FLAGS(R.string.chat_emoji_cat_flags, "\uD83C\uDFC1"),
}

@Immutable
data class Emoji(val glyph: String, val category: EmojiCategory, val name: String, val keywords: String)

/**
 * The full Unicode 15.1 emoji set (bundled `assets/emoji/emoji_v15_1.tsv`: glyph, group, CLDR name, keywords) with
 * search. Parsing is pure so it is unit-tested; [EmojiRepository] loads the asset once off the main thread.
 */
@Immutable
class EmojiCatalog(val all: ImmutableList<Emoji>) {
    private val byCategory: Map<EmojiCategory, ImmutableList<Emoji>> =
        all.groupBy { it.category }.mapValues { it.value.toImmutableList() }

    fun category(category: EmojiCategory): ImmutableList<Emoji> = byCategory[category] ?: EMPTY

    /**
     * Case-insensitive search over names and keywords. Results rank name-prefix matches first, then word-prefix
     * matches, then substring matches; catalog order breaks ties.
     */
    fun search(query: String, limit: Int = MAX_RESULTS): ImmutableList<Emoji> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return EMPTY
        return all.asSequence()
            .mapNotNull { emoji ->
                val name = emoji.name.lowercase(Locale.ROOT)
                val words = (name + " " + emoji.keywords.lowercase(Locale.ROOT)).split(' ')
                val rank = when {
                    name.startsWith(q) -> 0
                    words.any { it.startsWith(q) } -> 1
                    name.contains(q) || emoji.keywords.lowercase(Locale.ROOT).contains(q) -> 2
                    else -> return@mapNotNull null
                }
                rank to emoji
            }
            .sortedBy { it.first }
            .take(limit)
            .map { it.second }
            .toList()
            .toImmutableList()
    }

    companion object {
        const val ASSET = "emoji/emoji_v15_1.tsv"
        private const val MAX_RESULTS = 120
        private const val COLUMNS = 4
        private val EMPTY: ImmutableList<Emoji> = emptyList<Emoji>().toImmutableList()

        fun parse(reader: Reader): EmojiCatalog = EmojiCatalog(
            reader.useLines { lines ->
                lines.mapNotNull { line ->
                    val cols = line.split('\t')
                    if (cols.size < COLUMNS) return@mapNotNull null
                    val category = runCatching { EmojiCategory.valueOf(cols[1]) }.getOrNull() ?: return@mapNotNull null
                    Emoji(cols[0], category, cols[2], cols[3])
                }.toList()
            }.toImmutableList(),
        )
    }
}

/** Loads the [EmojiCatalog] once, on the IO dispatcher. */
@Singleton
class EmojiRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dispatchers: AetherDispatchers,
) {
    private val mutex = Mutex()
    private var cached: EmojiCatalog? = null

    suspend fun catalog(): EmojiCatalog = cached ?: mutex.withLock {
        cached ?: withContext(dispatchers.io) {
            context.assets.open(EmojiCatalog.ASSET).bufferedReader(Charsets.UTF_8).let(EmojiCatalog::parse)
        }.also { cached = it }
    }
}

/** The six emojis of the long-press quick bar (Phase 094): the user's double-tap emoji first, then the classics. */
object QuickReactions {
    val DEFAULTS: List<String> = listOf(
        "\u2764\uFE0F",
        "\uD83D\uDC4D",
        "\uD83D\uDE02",
        "\uD83D\uDE2E",
        "\uD83D\uDE22",
        "\uD83D\uDE4F",
    )
    const val SIZE = 6

    fun bar(quick: String, recents: List<String>): ImmutableList<String> =
        (listOf(quick) + recents + DEFAULTS).filter { it.isNotEmpty() }.distinct().take(SIZE).toImmutableList()
}
