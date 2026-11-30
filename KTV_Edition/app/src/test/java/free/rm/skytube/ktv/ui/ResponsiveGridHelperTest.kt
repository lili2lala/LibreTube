package free.rm.skytube.ktv.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ResponsiveGridHelperTest {

    @Test
    fun testSpanCountAcrossTargetSetTopBoxResolutions() {
        // 1280x720 at mdpi (density 1.0): left 70% ~ 896px, minCardWidth 260dp -> 3 columns
        assertEquals(3, ResponsiveGridHelper.calculateSpanCount(896, 1.0f, 260f))

        // 1280x720 at hdpi (density 1.5): left 70% ~ 896px (597dp), minCardWidth 210dp -> 2 columns
        assertEquals(2, ResponsiveGridHelper.calculateSpanCount(896, 1.5f, 210f))

        // 1280x800 at mdpi (density 1.0): left 70% ~ 896px, minCardWidth 260dp -> 3 columns
        assertEquals(3, ResponsiveGridHelper.calculateSpanCount(896, 1.0f, 260f))

        // 1920x1080 at hdpi (density 1.5): left 70% ~ 1344px (896dp), minCardWidth 260dp -> 3 columns
        assertEquals(3, ResponsiveGridHelper.calculateSpanCount(1344, 1.5f, 260f))

        // 1920x1080 at mdpi (density 1.0): left 70% ~ 1344px (1344dp), minCardWidth 260dp -> clamped to 4 columns
        assertEquals(4, ResponsiveGridHelper.calculateSpanCount(1344, 1.0f, 260f))

        // 1920x1080 at xhdpi (density 2.0): left 70% ~ 1344px (672dp), minCardWidth 225dp -> 2 columns
        assertEquals(2, ResponsiveGridHelper.calculateSpanCount(1344, 2.0f, 225f))
    }

    @Test
    fun testSpanCountInvalidInputsFallbackSafely() {
        assertEquals(3, ResponsiveGridHelper.calculateSpanCount(0, 1.0f, 220f))
        assertEquals(3, ResponsiveGridHelper.calculateSpanCount(800, 0f, 220f))
        assertEquals(2, ResponsiveGridHelper.calculateSpanCount(200, 1.0f, 260f))
    }

    @Test
    fun testFormatTimeMs() {
        assertEquals("0:00", ResponsiveGridHelper.formatTimeMs(0L))
        assertEquals("0:00", ResponsiveGridHelper.formatTimeMs(-500L))
        assertEquals("0:09", ResponsiveGridHelper.formatTimeMs(9_000L))
        assertEquals("3:45", ResponsiveGridHelper.formatTimeMs(225_000L))
        assertEquals("1:05:09", ResponsiveGridHelper.formatTimeMs(3_909_000L))
    }
}
