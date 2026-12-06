package com.example.danmuapiapp.ui.screen.settings

import com.example.danmuapiapp.data.util.DotEnvCodec
import org.junit.Assert.*
import org.junit.Test

class AssExportSettingsTest {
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
