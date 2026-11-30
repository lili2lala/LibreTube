package free.rm.skytube.ktv.model

import free.rm.skytube.businessobjects.YouTube.POJOs.YouTubeChannel
import free.rm.skytube.businessobjects.YouTube.POJOs.YouTubeVideo
import free.rm.skytube.ktv.source.SkyTubeVideoMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import java.time.Instant

class KtvVideoItemTest {

    @Test
    fun testSkyTubeVideoMapperMapsFieldsCorrectly() {
        val channel = YouTubeChannel("UC123456", "KTV Hits")
        val video = YouTubeVideo(
            "dQw4w9WgXcQ",
            "Classic Song Karaoke",
            "Karaoke version",
            215L,
            channel,
            10000L,
            Instant.EPOCH,
            true,
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"
        )

        val item = SkyTubeVideoMapper.fromYouTubeVideo(video)

        assertEquals("dQw4w9WgXcQ", item.videoId)
        assertEquals("Classic Song Karaoke", item.title)
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", item.thumbnailUrl)
        assertEquals("3:35", item.durationText)
        assertEquals(215, item.durationSeconds)
        assertEquals("KTV Hits", item.channelName)
        assertFalse(item.isLiveStream)
    }
}
