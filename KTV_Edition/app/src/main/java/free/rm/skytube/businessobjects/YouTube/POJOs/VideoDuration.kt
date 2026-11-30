/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2018 Ramon Mifsud), GPLv3.
 */
package free.rm.skytube.businessobjects.YouTube.POJOs

import java.util.regex.Pattern

/**
 * Converts seconds or ISO 8601 durations into human-readable strings (e.g. "3:45", "1:02:10").
 */
object VideoDuration {

    private val ISO_LARGE_UNIT = Regex("P\\d+[YMD].+")

    @JvmStatic
    fun toHumanReadableString(numberOfSeconds: Int): String {
        var remaining = numberOfSeconds
        val hours = remaining / 3600
        if (hours >= 24) {
            return "inf."
        }
        remaining -= hours * 3600
        val minutes = remaining / 60
        val seconds = remaining % 60

        val sb = StringBuilder()
        if (hours > 0) {
            sb.append(hours).append(':')
            if (minutes < 10) {
                sb.append('0')
            }
        }
        sb.append(minutes).append(':')
        if (seconds < 10) {
            sb.append('0')
        }
        sb.append(seconds)
        return sb.toString()
    }

    @JvmStatic
    fun toHumanReadableString(iso8601Duration: String): String {
        if (ISO_LARGE_UNIT.matches(iso8601Duration)) {
            return "inf."
        }

        val hours = getPart(iso8601Duration, 'H')
        var minutes = getPart(iso8601Duration, 'M') ?: "0"
        val rawSeconds = getPart(iso8601Duration, 'S')
        val seconds = when {
            rawSeconds == null -> "00"
            rawSeconds.length == 1 -> "0$rawSeconds"
            else -> rawSeconds
        }

        var str = ""
        if (hours != null) {
            str = hours
            if (minutes.length == 1) {
                minutes = "0$minutes"
            }
        }

        str = if (str.isEmpty()) minutes else "$str:$minutes"
        str = if (str.isEmpty()) seconds else "$str:$seconds"
        return str
    }

    private fun getPart(iso8601Duration: String, which: Char): String? {
        require(which == 'H' || which == 'M' || which == 'S') {
            "Expecting 'H'/'M'/'S'; got $which"
        }
        val matcher = Pattern.compile("(\\d+)$which").matcher(iso8601Duration)
        return if (matcher.find()) matcher.group(1) else null
    }
}
