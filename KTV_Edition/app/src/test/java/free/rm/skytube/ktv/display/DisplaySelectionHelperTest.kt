package free.rm.skytube.ktv.display

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class DisplaySelectionHelperTest {

    private val primaryVga = DisplayDescriptor(
        displayId = 0,
        name = "VGA Touch Screen",
        widthPx = 1280,
        heightPx = 720,
        isValid = true,
        isStateOff = false,
        isPrivate = false,
        isPresentationCategory = false
    )

    private val hdmi1080p = DisplayDescriptor(
        displayId = 1,
        name = "HDMI Screen",
        widthPx = 1920,
        heightPx = 1080,
        isValid = true,
        isStateOff = false,
        isPrivate = false,
        isPresentationCategory = true
    )

    @Test
    fun singleScreenReturnsNullForSafeVgaFallback() {
        val selected = DisplaySelectionHelper.selectSecondaryDisplay(
            presentationDisplays = emptyList(),
            allDisplays = listOf(primaryVga),
            primaryDisplayId = 0
        )
        assertNull(selected)
    }

    @Test
    fun standardPresentationDisplayIsPreferred() {
        val selected = DisplaySelectionHelper.selectSecondaryDisplay(
            presentationDisplays = listOf(hdmi1080p),
            allDisplays = listOf(primaryVga, hdmi1080p),
            primaryDisplayId = 0
        )
        assertEquals(1, selected?.displayId)
        assertEquals("1920×1080", selected?.resolutionText)
    }

    @Test
    fun fallbackSelectsSecondaryDisplayWhenRomOmitsPresentationFlag() {
        // Simulates older RK3288 / HiSilicon / Allwinner Android 5–7 ROMs
        val legacyRomHdmi = DisplayDescriptor(
            displayId = 2,
            name = "HDMI-OUT",
            widthPx = 1920,
            heightPx = 1080,
            isValid = true,
            isStateOff = false,
            isPrivate = false,
            isPresentationCategory = false
        )
        val privateVirtual = DisplayDescriptor(
            displayId = 3,
            name = "VirtualOverlay",
            widthPx = 3840,
            heightPx = 2160,
            isValid = true,
            isStateOff = false,
            isPrivate = true,
            isPresentationCategory = false
        )

        val selected = DisplaySelectionHelper.selectSecondaryDisplay(
            presentationDisplays = emptyList(),
            allDisplays = listOf(primaryVga, legacyRomHdmi, privateVirtual),
            primaryDisplayId = 0
        )
        assertEquals(2, selected?.displayId)
    }

    @Test
    fun poweredOffOrInvalidSecondaryDisplayIsIgnored() {
        val offHdmi = hdmi1080p.copy(isStateOff = true)
        val invalidHdmi = hdmi1080p.copy(displayId = 4, isValid = false)

        val selected = DisplaySelectionHelper.selectSecondaryDisplay(
            presentationDisplays = listOf(offHdmi, invalidHdmi),
            allDisplays = listOf(primaryVga, offHdmi, invalidHdmi),
            primaryDisplayId = 0
        )
        assertNull(selected)
    }
}
