package app.ridgelink.core

import app.ridgelink.core.map.MapStyleFonts
import java.net.HttpURLConnection
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MapStyleFontsTest {
    @Test
    fun darkAndLibertyStylesServeTheChosenFontAndRejectMapLibreDefault() {
        for (styleUrl in listOf(
            "https://tiles.openfreemap.org/styles/dark",
            "https://tiles.openfreemap.org/styles/liberty",
        )) {
            val styleJson = get(styleUrl)
            val stacks = MapStyleFonts.fontStacks(styleJson)
            val chosen = MapStyleFonts.choose(styleJson)
            assertTrue(stacks.isNotEmpty(), "$styleUrl has no text-font stacks")
            assertTrue(chosen in stacks, "$styleUrl does not list chosen stack $chosen in $stacks")
            assertTrue(MapStyleFonts.serves(styleJson, chosen))
            assertFalse(MapStyleFonts.MAPLIBRE_DEFAULT in stacks)
            assertEquals(200, status(MapStyleFonts.glyphRangeUrl(MapStyleFonts.glyphsUrl(styleJson)!!, chosen)))
            assertEquals(
                404,
                status(MapStyleFonts.glyphRangeUrl(MapStyleFonts.glyphsUrl(styleJson)!!, MapStyleFonts.MAPLIBRE_DEFAULT)),
            )
        }
    }

    @Test
    fun libertyAndDarkBothOfferNotoSansRegular() {
        val dark = MapStyleFonts.fontStacks(get("https://tiles.openfreemap.org/styles/dark"))
        val liberty = MapStyleFonts.fontStacks(get("https://tiles.openfreemap.org/styles/liberty"))
        assertTrue(MapStyleFonts.OPENFREEMAP_REGULAR in dark)
        assertTrue(MapStyleFonts.OPENFREEMAP_REGULAR in liberty)
        assertEquals(MapStyleFonts.OPENFREEMAP_REGULAR, MapStyleFonts.choose(get("https://tiles.openfreemap.org/styles/dark")))
        assertEquals(MapStyleFonts.OPENFREEMAP_REGULAR, MapStyleFonts.choose(get("https://tiles.openfreemap.org/styles/liberty")))
    }

    @Test
    fun parserReadsLiteralAndNestedFontStacks() {
        val style = """
            {"glyphs":"https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf",
             "layers":[
               {"layout":{"text-font":["Noto Sans Regular"]}},
               {"layout":{"text-font":["literal",["Noto Sans Bold"]]}}
             ]}
        """.trimIndent()
        assertEquals(
            listOf(listOf("Noto Sans Regular"), listOf("Noto Sans Bold")),
            MapStyleFonts.fontStacks(style),
        )
        assertEquals(listOf("Noto Sans Regular"), MapStyleFonts.choose(style))
    }

    private fun get(url: String): String {
        val connection = open(url)
        connection.inputStream.bufferedReader().use { reader ->
            assertEquals(200, connection.responseCode, url)
            return reader.readText()
        }
    }

    private fun status(url: String): Int {
        val connection = open(url)
        return try {
            connection.responseCode
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.setRequestProperty("User-Agent", "Ridgelink/0.5.4 (+https://github.com/notoryxappdev/Notoryx-Ridgelink)")
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.instanceFollowRedirects = true
        return connection
    }
}
