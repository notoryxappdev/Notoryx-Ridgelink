package app.ridgelink

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MapSymbolFontTest {
    @Test
    fun everySymbolLayerSetsATextFont() {
        val source = listOf(
            File("src/main/java/app/ridgelink/ui/MapScreen.kt"),
            File("app/src/main/java/app/ridgelink/ui/MapScreen.kt"),
        ).first { it.isFile }.readText()
        val installs = source.substringAfter("private fun installLayers").substringBefore("private fun renderNodes")
        val symbolCount = Regex("""SymbolLayer\(""").findAll(installs).count()
        val textFontCount = Regex("""textFont\(""").findAll(installs).count()
        assertTrue("installLayers should add symbol layers", symbolCount >= 3)
        assertTrue(
            "every symbol layer should set textFont, found $textFontCount textFont calls for $symbolCount symbol layers",
            textFontCount >= symbolCount,
        )
        assertTrue(installs.contains("MapStyleFonts.choose"))
        assertTrue(installs.contains("CircleLayer(NODE_DOT"))
    }
}
