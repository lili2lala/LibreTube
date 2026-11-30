/*
 * SkyTube KTV Edition
 * Based on SkyTube (Copyright (C) 2023 Zsombor Gegesy), GPLv3.
 */
package free.rm.skytube.businessobjects.YouTube.newpipe

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

class ChannelIdTest {

    @Test
    fun testDifference() {
        val id = ChannelId("UCzv_x7BkLO4uxOzPkuijTjA")
        val id2 = ChannelId("UCF6BQExwkd4Fmk1Nx_G6Fmw")
        Assertions.assertNotEquals(id, id2, "ChannelId.equals works")
        Assertions.assertNotEquals(id.hashCode(), id2.hashCode(), "ChannelId.hashCode works")
        Assertions.assertNotEquals(id.rawId, id2.rawId, "ChannelId.rawId works")
    }

    @Test
    fun testEquality() {
        val id = ChannelId("UCzv_x7BkLO4uxOzPkuijTjA")
        val id2 = ChannelId("UCzv_x7BkLO4uxOzPkuijTjA")
        assertChannelIdsEqual(id, id2)
    }

    @Test
    fun testConversionFromUrl() {
        val id = ChannelId("https://www.youtube.com/channel/UCF6BQExwkd4Fmk1Nx_G6Fmw")
        val id2 = ChannelId("UCF6BQExwkd4Fmk1Nx_G6Fmw")
        assertChannelIdsEqual(id, id2)
    }

    @Test
    fun testConversion() {
        val id = ChannelId("channel/UCbx1TZgxfIauUZyPuBzEwZg")
        val id2 = ChannelId("UCbx1TZgxfIauUZyPuBzEwZg")
        assertChannelIdsEqual(id, id2)
    }

    private fun assertChannelIdsEqual(id: ChannelId, id2: ChannelId) {
        Assertions.assertEquals(id, id2, "ChannelId.equals works")
        Assertions.assertEquals(id.hashCode(), id2.hashCode(), "ChannelId.hashCode works")
        Assertions.assertEquals(id.rawId, id2.rawId, "ChannelId.rawId works")
    }
}
