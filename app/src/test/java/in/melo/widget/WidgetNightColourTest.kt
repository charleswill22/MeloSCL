package `in`.melo.widget

import android.content.res.Configuration
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Google design's widget play button has its own dark-mode colours. */
class WidgetNightColourTest {
    private val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }

    @Test
    fun darkModeColoursExistBeforeAndFromAndroid12() {
        for (folder in listOf("values-night", "values-night-v31")) {
            val text = File(res, "$folder/widget_material_colors.xml").readText()
            assertTrue(folder, text.contains("name=\"widget_material_container\""))
            assertTrue(folder, text.contains("name=\"widget_material_on_container\""))
        }
    }

    @Test
    fun nightBitsChangeAndTheRestStays() {
        val base = Configuration.UI_MODE_TYPE_NORMAL or Configuration.UI_MODE_NIGHT_NO
        val night = WidgetDesign.nightUiMode(base, night = true)
        assertEquals(Configuration.UI_MODE_NIGHT_YES, night and Configuration.UI_MODE_NIGHT_MASK)
        assertEquals(Configuration.UI_MODE_TYPE_NORMAL, night and Configuration.UI_MODE_TYPE_MASK)
        assertEquals(base, WidgetDesign.nightUiMode(night, night = false))
    }
}
