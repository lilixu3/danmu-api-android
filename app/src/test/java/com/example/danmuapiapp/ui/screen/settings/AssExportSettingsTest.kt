package com.example.danmuapiapp.ui.screen.settings

import com.example.danmuapiapp.data.util.DotEnvCodec
import org.junit.Assert.*
import org.junit.Test

class AssExportSettingsTest {
    @Test fun resolutionMatchesCoreChoicesAndNormalizesExistingValues() {
        val resolution = AssExportField.ASS_RESOLUTION
        assertEquals("1080p", resolution.readValue(emptyMap()))
        assertEquals("4k", resolution.readValue(mapOf("ASS_RESOLUTION" to " 4K ")))
        assertEquals(listOf("720p", "1080p", "4k"), assResolutions)
        assertTrue(assResolutions.all(resolution::accepts))
        assertFalse(resolution.accepts("1440p"))
        assertFalse(resolution.accepts(""))
    }

    @Test fun layoutControlsAcceptCoreBoundsAndFractionalWidths() {
        for ((field, max) in mapOf(AssExportField.ASS_OUTLINE to 10,
            AssExportField.ASS_LINE_GAP to 20, AssExportField.ASS_SIDE_MARGIN to 20)) {
            assertEquals("2", field.readValue(emptyMap()))
            assertTrue(field.accepts("0"))
            assertTrue(field.accepts("1.5"))
            assertTrue(field.accepts(max.toString()))
            assertFalse(field.accepts((max + 1).toString()))
            assertFalse(field.accepts("-0.1"))
            assertFalse(field.accepts("NaN"))
        }
    }

    @Test fun layoutRoundTripsWithOriginalStyleAndUnrelatedSettings() {
        val input = "ASS_BOLD=true\nASS_FONT_SIZE=42\nASS_LINE_GAP=3\n"
        val changes = mapOf(AssExportField.ASS_RESOLUTION to "720p", AssExportField.ASS_OUTLINE to "2",
            AssExportField.ASS_LINE_GAP to "8", AssExportField.ASS_SIDE_MARGIN to "5")
        val env = DotEnvCodec.parse(updateAssSettings(input, changes))
        changes.forEach { (field, value) -> assertEquals(value, field.readValue(env)) }
        assertEquals("true", env["ASS_BOLD"])
        assertEquals("42", env["ASS_FONT_SIZE"])
    }

    @Test fun editingOnlyAssFieldsPreservesCoreSettings() {
        val input = "# font\nASS_OPACITY=80\nTOKEN=keep\nASS_OPACITY=90\n"
        val updated = updateAssSettings(input, mapOf(AssExportField.ASS_OPACITY to "0",
            AssExportField.ASS_FONT_NAME to "Noto Sans CJK SC"))
        val env = DotEnvCodec.parse(updated)
        assertTrue(updated.startsWith("# font\n"))
        assertEquals("keep", env["TOKEN"])
        assertEquals("0", env["ASS_OPACITY"])
        assertEquals("Noto Sans CJK SC", env["ASS_FONT_NAME"])
        assertNull(env["ASS_FONT_SIZE"])
    }

    @Test fun coreRangesAllowZeroOpacityAndFractionalDurations() {
        assertTrue(AssExportField.entries.all { it.accepts(it.default) })
        assertTrue(AssExportField.ASS_OPACITY.accepts("0"))
        assertTrue(AssExportField.ASS_STATIC_DURATION.accepts("2.5"))
        assertFalse(AssExportField.ASS_DISPLAY_AREA.accepts("9"))
        assertFalse(AssExportField.ASS_SCROLL_DURATION.accepts("NaN"))
        assertFalse(AssExportField.ASS_FONT_NAME.accepts("A,B"))
    }
}
