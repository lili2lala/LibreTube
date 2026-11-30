package free.rm.skytube.app

import free.rm.skytube.businessobjects.YouTube.VideoStream.VideoQuality
import free.rm.skytube.businessobjects.YouTube.VideoStream.VideoResolution
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream

class StreamSelectionPolicyTest {

    @Test
    fun testBestVideoQualitySelection() {
        val policy = StreamSelectionPolicy(
            false,
            VideoResolution.RES_1080P,
            VideoResolution.RES_480P,
            VideoQuality.BEST_QUALITY
        )
        assertSelectedResolution(policy, "1080P", "480P", "720P", "1080P", "1440P")
        assertSelectedResolution(policy, "1080P", "480P", "720P", "1080P")
        assertSelectedResolution(policy, "720P", "480P", "720P")
        assertSelectedResolution(policy, null, "144P", "1440P")
    }

    @Test
    fun testLeastNetworkUsageSelection() {
        val policy = StreamSelectionPolicy(
            false,
            VideoResolution.RES_1080P,
            VideoResolution.RES_480P,
            VideoQuality.LEAST_BANDWIDTH
        )
        assertSelectedResolution(policy, "480P", "144P", "480P", "720P", "1080P", "1440P")
        assertSelectedResolution(policy, "480P", "480P", "720P", "1080P")
        assertSelectedResolution(policy, "720P", "720P", "1080P")
        assertSelectedResolution(policy, null, "144P", "1440P")
    }

    @Test
    fun testBetterFormatSelection() {
        val policy = StreamSelectionPolicy(
            false,
            VideoResolution.RES_1080P,
            VideoResolution.RES_480P,
            VideoQuality.BEST_QUALITY
        )
        assertSelectedFormat(policy, MediaFormat.MPEG_4, MediaFormat.v3GPP, MediaFormat.MPEG_4)
        assertSelectedFormat(policy, MediaFormat.MPEG_4, MediaFormat.v3GPP, MediaFormat.WEBM, MediaFormat.MPEG_4)
        assertSelectedFormat(policy, MediaFormat.WEBM, MediaFormat.v3GPP, MediaFormat.WEBM)
        assertSelectedFormat(policy, MediaFormat.MPEG_4, MediaFormat.VTT, MediaFormat.MPEG_4)
    }

    @Test
    fun testBetterFormatSelectionForLeastBandwidth() {
        val policy = StreamSelectionPolicy(
            false,
            VideoResolution.RES_1080P,
            VideoResolution.RES_480P,
            VideoQuality.LEAST_BANDWIDTH
        )
        assertSelectedFormat(policy, MediaFormat.MPEG_4, MediaFormat.v3GPP, MediaFormat.MPEG_4)
        assertSelectedFormat(policy, MediaFormat.MPEG_4, MediaFormat.v3GPP, MediaFormat.WEBM, MediaFormat.MPEG_4)
        assertSelectedFormat(policy, MediaFormat.WEBM, MediaFormat.v3GPP, MediaFormat.WEBM)
        assertSelectedFormat(policy, MediaFormat.MPEG_4, MediaFormat.VTT, MediaFormat.MPEG_4)
    }

    @Suppress("DEPRECATION")
    private fun assertSelectedResolution(
        policy: StreamSelectionPolicy,
        expectedResolution: String?,
        vararg resolutions: String
    ) {
        val streamInfo = createStreamsByResolutions(*resolutions)
        val selection = policy.select(streamInfo)
        if (expectedResolution != null) {
            Assertions.assertEquals(
                expectedResolution,
                selection?.videoStream?.resolution,
                "Expecting $policy, available resolutions: ${resolutions.toList()}"
            )
        } else {
            Assertions.assertNull(selection, "Nothing should match")
        }
    }

    private fun assertSelectedFormat(
        policy: StreamSelectionPolicy,
        expectedFormat: MediaFormat?,
        vararg mediaFormats: MediaFormat
    ) {
        val streamInfo = createStreamsByFormats(*mediaFormats)
        val selection = policy.select(streamInfo)
        if (expectedFormat != null) {
            Assertions.assertEquals(
                expectedFormat,
                selection?.videoStream?.format,
                "Expecting $policy, available formats: ${mediaFormats.toList()}"
            )
        } else {
            Assertions.assertNull(selection, "Nothing should match")
        }
    }

    private fun createStreamsByFormats(vararg mediaFormats: MediaFormat): StreamInfo {
        val streams = mediaFormats.map { mediaFormat ->
            VideoStream.Builder()
                .setId("id-${mediaFormat.hashCode()}")
                .setContent("url/$mediaFormat", true)
                .setMediaFormat(mediaFormat)
                .setResolution("1080P")
                .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
                .setIsVideoOnly(false)
                .build()
        }
        return createStreams(streams)
    }

    private fun createStreamsByResolutions(vararg resolutions: String): StreamInfo {
        val streams = resolutions.map { resolution ->
            VideoStream.Builder()
                .setId("id-${resolution.hashCode()}")
                .setContent("url/$resolution", true)
                .setMediaFormat(MediaFormat.WEBM)
                .setResolution(resolution)
                .setIsVideoOnly(false)
                .setDeliveryMethod(DeliveryMethod.DASH)
                .build()
        }
        return createStreams(streams)
    }

    private fun createStreams(streams: List<VideoStream>): StreamInfo {
        return StreamInfo(0, "url", "originalUrl", StreamType.VIDEO_STREAM, "id", "name", -1).apply {
            videoStreams = streams
        }
    }
}
