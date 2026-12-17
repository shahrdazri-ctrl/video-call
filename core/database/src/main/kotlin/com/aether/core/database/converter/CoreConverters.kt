package com.aether.core.database.converter

import androidx.room.TypeConverter
import com.aether.core.common.id.Ulid
import java.time.Instant

/**
 * Converters for the identifier and time primitives.
 * - [Ulid] is stored as its canonical 26-char Crockford Base32 text, which sorts identically to the binary
 *   form, so `ORDER BY id` is chronological.
 * - [Instant] is stored as epoch milliseconds (INTEGER), the resolution used by every wire timestamp.
 */
object CoreConverters {
    @TypeConverter
    @JvmStatic
    fun ulidToText(value: Ulid?): String? = value?.toString()

    @TypeConverter
    @JvmStatic
    fun textToUlid(value: String?): Ulid? = value?.let(Ulid::parse)

    @TypeConverter
    @JvmStatic
    fun instantToMillis(value: Instant?): Long? = value?.toEpochMilli()

    @TypeConverter
    @JvmStatic
    fun millisToInstant(value: Long?): Instant? = value?.let(Instant::ofEpochMilli)
}
