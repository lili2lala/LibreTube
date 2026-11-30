/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2020 Zsombor Gegesy), GPLv3.
 */
package free.rm.skytube.app

import android.content.Context
import android.net.Uri
import free.rm.skytube.BuildConfig
import free.rm.skytube.R
import free.rm.skytube.businessobjects.Logger
import free.rm.skytube.businessobjects.YouTube.VideoStream.VideoQuality
import free.rm.skytube.businessobjects.YouTube.VideoStream.VideoResolution
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream

/**
 * Selects optimal YouTube video/audio streams for ARMv7 Android 5–9 KTV playback,
 * prioritizing H.264 (MPEG_4) over WEBM/3GPP for reliable hardware decoding.
 */
class StreamSelectionPolicy(
    private val allowVideoOnly: Boolean,
    maxResolution: VideoResolution?,
    minResolution: VideoResolution?,
    private val videoQuality: VideoQuality
) {
    private val maxResolution: VideoResolution? =
        if (maxResolution != VideoResolution.RES_UNKNOWN) maxResolution else null
    private val minResolution: VideoResolution? =
        if (minResolution != VideoResolution.RES_UNKNOWN) minResolution else null

    fun withAllowVideoOnly(newValue: Boolean): StreamSelectionPolicy {
        return StreamSelectionPolicy(newValue, maxResolution, minResolution, videoQuality)
    }

    fun select(streamInfo: StreamInfo): StreamSelection? {
        val videoStreamWithResolution = pickVideo(streamInfo) ?: return null
        return if (videoStreamWithResolution.videoStream.isVideoOnly) {
            val audioStream = pickAudio(streamInfo) ?: return null
            StreamSelection(
                videoStreamWithResolution.videoStream,
                videoStreamWithResolution.resolution,
                audioStream
            )
        } else {
            StreamSelection(
                videoStreamWithResolution.videoStream,
                videoStreamWithResolution.resolution,
                null
            )
        }
    }

    override fun toString(): String {
        val sb = StringBuilder("StreamSelectionPolicy{")
        sb.append("allowVideoOnly=").append(allowVideoOnly)
        if (maxResolution != null) {
            sb.append(", maxResolution=").append(maxResolution)
        }
        if (minResolution != null) {
            sb.append(", minResolution=").append(minResolution)
        }
        sb.append(", videoQuality=").append(videoQuality)
        sb.append('}')
        return sb.toString()
    }

    fun getErrorMessage(context: Context): String {
        val min = minResolution?.name ?: "*"
        val max = maxResolution?.name ?: "*"
        return context.getString(R.string.video_stream_not_found_with_request_resolution, min, max)
    }

    private fun pickAudio(streamInfo: StreamInfo): AudioStream? {
        if (BuildConfig.DEBUG) {
            for (audioStream in streamInfo.audioStreams) {
                Logger.d(this, "AudioStream %s", toHumanReadable(audioStream))
            }
        }
        var best: AudioStream? = null
        for (audioStream in streamInfo.audioStreams) {
            if (isOriginalAudio(audioStream) && isBetter(best, audioStream)) {
                if (BuildConfig.DEBUG) {
                    Logger.d(this, "better %s -> %s", toHumanReadable(best), toHumanReadable(audioStream))
                }
                best = audioStream
            }
        }
        if (BuildConfig.DEBUG) {
            Logger.d(this, "best %s", toHumanReadable(best))
        }
        return best
    }

    private fun isBetter(best: AudioStream?, other: AudioStream): Boolean {
        if (best == null) return true
        return when (videoQuality) {
            VideoQuality.LEAST_BANDWIDTH -> other.averageBitrate < best.averageBitrate
            VideoQuality.BEST_QUALITY -> best.averageBitrate < other.averageBitrate
        }
    }

    private fun pickVideo(streamInfo: StreamInfo): VideoStreamWithResolution? {
        val streams: List<VideoStream> = if (allowVideoOnly) {
            ArrayList<VideoStream>(streamInfo.videoStreams).apply {
                addAll(streamInfo.videoOnlyStreams)
            }
        } else {
            streamInfo.videoStreams
        }
        if (BuildConfig.DEBUG) {
            for (vs in streams) {
                Logger.d(this, "found %s", VideoStreamWithResolution.toHumanReadable(vs))
            }
        }
        return pick(streams)
    }

    private fun pick(streams: Collection<VideoStream>): VideoStreamWithResolution? {
        var best: VideoStreamWithResolution? = null
        for (stream in streams) {
            val candidate = VideoStreamWithResolution(stream)
            if (isAllowed(candidate.resolution) &&
                isAllowedVideoFormat(candidate.videoStream.format) &&
                stream.isUrl
            ) {
                when (videoQuality) {
                    VideoQuality.BEST_QUALITY -> {
                        if (candidate.isBetterQualityThan(best)) {
                            if (BuildConfig.DEBUG) {
                                Logger.d(
                                    this,
                                    "better quality %s -> %s",
                                    VideoStreamWithResolution.toHumanReadable(best),
                                    VideoStreamWithResolution.toHumanReadable(candidate)
                                )
                            }
                            best = candidate
                        }
                    }
                    VideoQuality.LEAST_BANDWIDTH -> {
                        if (candidate.isLessNetworkUsageThan(best)) {
                            if (BuildConfig.DEBUG) {
                                Logger.d(
                                    this,
                                    "less network %s -> %s",
                                    VideoStreamWithResolution.toHumanReadable(best),
                                    VideoStreamWithResolution.toHumanReadable(candidate)
                                )
                            }
                            best = candidate
                        }
                    }
                }
            }
        }
        if (BuildConfig.DEBUG) {
            Logger.d(this, "best -> %s", VideoStreamWithResolution.toHumanReadable(best))
        }
        return best
    }

    private fun isAllowed(resolution: VideoResolution): Boolean {
        if (minResolution != null && minResolution.isBetterQualityThan(resolution)) {
            return false
        }
        if (maxResolution != null && resolution.isBetterQualityThan(maxResolution)) {
            return false
        }
        return true
    }

    private fun isAllowedVideoFormat(format: MediaFormat?): Boolean {
        return format != null && VIDEO_FORMAT_QUALITY.contains(format)
    }

    private class VideoStreamWithResolution(val videoStream: VideoStream) {
        val resolution: VideoResolution =
            VideoResolution.resolutionToVideoResolution(videoStream.resolution)

        fun isBetterQualityThan(other: VideoStreamWithResolution?): Boolean {
            return other == null ||
                resolution.isBetterQualityThan(other.resolution) ||
                (resolution == other.resolution && isSecondBetterFormat(other.videoStream, videoStream))
        }

        fun isLessNetworkUsageThan(other: VideoStreamWithResolution?): Boolean {
            return other == null ||
                resolution.isLessNetworkUsageThan(other.resolution) ||
                (resolution == other.resolution && isSecondBetterFormat(other.videoStream, videoStream))
        }

        fun toHumanReadable(): String {
            return "VideoStream(${resolution.name}, format=${videoStream.format}, codec=${videoStream.codec}, quality=${videoStream.quality},videoOnly=${videoStream.isVideoOnly},isUrl=${videoStream.isUrl},delivery=${videoStream.deliveryMethod})"
        }

        companion object {
            fun toHumanReadable(v: VideoStreamWithResolution?): String = v?.toHumanReadable() ?: "NULL"
            fun toHumanReadable(v: VideoStream?): String =
                if (v != null) VideoStreamWithResolution(v).toHumanReadable() else "NULL"
        }
    }

    class StreamSelection internal constructor(
        val videoStream: VideoStream,
        val resolution: VideoResolution,
        val audioStream: AudioStream?
    ) {
        val videoStreamUri: Uri?
            get() = if (videoStream.isUrl) Uri.parse(videoStream.content) else null

        val audioStreamUri: Uri?
            get() = if (audioStream != null && audioStream.isUrl) Uri.parse(audioStream.content) else null
    }

    companion object {
        // Prioritize MPEG_4 (H.264) for reliable hardware decoding on ARMv7 Android 5-9 set-top boxes
        private val VIDEO_FORMAT_QUALITY: List<MediaFormat> = listOf(
            MediaFormat.MPEG_4,
            MediaFormat.WEBM,
            MediaFormat.v3GPP
        )

        private fun toHumanReadable(audioStream: AudioStream?): String {
            return if (audioStream != null) {
                "AudioStream(${audioStream.averageBitrate}, ${audioStream.format}, codec=${audioStream.codec}, q=${audioStream.quality}, isUrl=${audioStream.isUrl},delivery=${audioStream.deliveryMethod})"
            } else {
                "NULL"
            }
        }

        private fun isOriginalAudio(audioStream: AudioStream): Boolean {
            val trackType = audioStream.audioTrackType
            return trackType == null || trackType == AudioTrackType.ORIGINAL
        }

        private fun isSecondBetterFormat(stream1: VideoStream, stream2: VideoStream): Boolean {
            val format1Idx = VIDEO_FORMAT_QUALITY.indexOf(stream1.format)
            val format2Idx = VIDEO_FORMAT_QUALITY.indexOf(stream2.format)
            if (format2Idx < 0) return false
            if (format1Idx < 0) return true
            return format2Idx < format1Idx
        }
    }
}
