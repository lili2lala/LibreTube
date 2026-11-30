/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2019 Zsombor Gegesy), GPLv3.
 */
package free.rm.skytube.app

import java.text.DecimalFormat
import java.text.NumberFormat

object Utils {
    private val speedFormatter: NumberFormat = DecimalFormat("0.0x")

    @JvmStatic
    fun formatSpeed(speed: Double): String = speedFormatter.format(speed)

    @JvmStatic
    fun isTrue(flag: Boolean, message: String?) {
        if (!flag) {
            throw IllegalArgumentException("Error: $message")
        }
    }

    @JvmStatic
    fun isEmpty(str: String?): Boolean = str.isNullOrEmpty()

    @JvmStatic
    fun min(a: Int?, b: Int?): Int? {
        if (a == null) return b
        return if (b != null) kotlin.math.min(a, b) else a
    }

    @JvmStatic
    fun hash(vararg obj: Any?): Int = obj.contentHashCode()

    @JvmStatic
    fun removeChannelIdPrefix(channelId: String): String {
        return if (channelId.contains("channel/")) {
            channelId.split("channel/")[1]
        } else {
            channelId
        }
    }

    @JvmStatic
    fun makePlaceholders(len: Int): String {
        if (len < 1) {
            throw RuntimeException("No placeholders")
        }
        return Array(len) { "?" }.joinToString(",")
    }
}
