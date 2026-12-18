package com.aether.feature.stories.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.aether.feature.stories.R

private const val MINUTES_PER_HOUR = 60L

/** "now", "12 min", "3 h" — compact age shown next to the author and in the viewers list. */
@Composable
fun ageLabel(minutesAgo: Long): String = when {
    minutesAgo < 1 -> stringResource(R.string.stories_just_now)
    minutesAgo < MINUTES_PER_HOUR -> pluralStringResource(R.plurals.stories_minutes_ago, minutesAgo.toInt(), minutesAgo.toInt())
    else -> (minutesAgo / MINUTES_PER_HOUR).toInt().let { pluralStringResource(R.plurals.stories_hours_ago, it, it) }
}
