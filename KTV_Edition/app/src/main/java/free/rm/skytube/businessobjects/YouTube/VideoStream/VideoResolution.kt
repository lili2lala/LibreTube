/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2015 Ramon Mifsud), GPLv3.
 */
package free.rm.skytube.businessobjects.YouTube.VideoStream

import java.util.regex.Pattern

/**
 * Video resolution (e.g. 720p, 1080p).
 */
enum class VideoResolution(val id: Int, val verticalPixels: Int) {
    RES_UNKNOWN(-1, -1),
    RES_144P(0, 144),
    RES_240P(1, 240),
    RES_360P(2, 360),
    RES_480P(3, 480),
    RES_720P(4, 720),
    RES_1080P(5, 1080),
    RES_1440P(6, 1440),
    RES_2160P(7, 2160);

    override fun toString(): String = "${verticalPixels}p"

    fun getLowerVideoResolution(): VideoResolution {
        if (this == RES_UNKNOWN) {
            return RES_UNKNOWN
        }
        return values()[this.id]
    }

    fun isBetterQualityThan(other: VideoResolution): Boolean = this.ordinal > other.ordinal

    fun isLessNetworkUsageThan(other: VideoResolution): Boolean =
        this != RES_UNKNOWN && this.ordinal < other.ordinal

    companion object {
        @JvmField
        val DEFAULT_VIDEO_RES_ID: Int = RES_1080P.id

        private val NUMBERS: Pattern = Pattern.compile("[0-9]+")

        @JvmStatic
        fun resolutionToVideoResolution(resolution: String?): VideoResolution {
            if (resolution.isNullOrEmpty()) {
                return RES_UNKNOWN
            }
            val matcher = NUMBERS.matcher(resolution)
            if (matcher.find()) {
                val verticalPixel = matcher.group().toIntOrNull() ?: return RES_UNKNOWN
                return values().firstOrNull { it.verticalPixels == verticalPixel } ?: RES_UNKNOWN
            }
            return RES_UNKNOWN
        }

        @JvmStatic
        fun videoResIdToVideoResolution(resIdString: String?): VideoResolution {
            if (resIdString.isNullOrEmpty()) {
                return RES_UNKNOWN
            }
            val resId = resIdString.toIntOrNull() ?: return RES_UNKNOWN
            return values().firstOrNull { it.id == resId } ?: RES_UNKNOWN
        }
    }
}
