package app.ridgelink.core.map

/**
 * Picks a MapLibre text-font stack from a style's own layers and glyph URL.
 * OpenFreeMap serves Noto Sans. MapLibre's default Open Sans stack is not on that server.
 */
object MapStyleFonts {
    val OPENFREEMAP_REGULAR: List<String> = listOf("Noto Sans Regular")
    val MAPLIBRE_DEFAULT: List<String> = listOf("Open Sans Regular", "Arial Unicode MS Regular")

    fun glyphsUrl(styleJson: String): String? =
        Regex(""""glyphs"\s*:\s*"([^"]+)"""").find(styleJson)?.groupValues?.get(1)

    fun fontStacks(styleJson: String): List<List<String>> {
        val stacks = linkedSetOf<List<String>>()
        var index = 0
        while (true) {
            val key = styleJson.indexOf("\"text-font\"", index)
            if (key < 0) break
            val colon = styleJson.indexOf(':', key + 11)
            if (colon < 0) break
            val valueStart = styleJson.indexOfFirst(colon + 1) { !it.isWhitespace() }
            if (valueStart < 0) break
            collectStacks(styleJson, valueStart, stacks)
            index = key + 11
        }
        return stacks.toList()
    }

    fun choose(styleJson: String): List<String> {
        val stacks = fontStacks(styleJson)
        stacks.firstOrNull { it == OPENFREEMAP_REGULAR }?.let { return it }
        stacks.firstOrNull { stack -> stack.any { name -> name.contains("Regular") } }?.let { return it }
        stacks.firstOrNull()?.let { return it }
        val glyphs = glyphsUrl(styleJson).orEmpty()
        if (glyphs.contains("openfreemap.org")) return OPENFREEMAP_REGULAR
        return emptyList()
    }

    fun serves(styleJson: String, stack: List<String>): Boolean {
        if (stack.isEmpty()) return false
        if (stack in fontStacks(styleJson)) return true
        val glyphs = glyphsUrl(styleJson).orEmpty()
        return glyphs.contains("openfreemap.org") && stack == OPENFREEMAP_REGULAR
    }

    fun glyphRangeUrl(glyphsTemplate: String, stack: List<String>, range: String = "0-255"): String {
        val fontstack = stack.joinToString(",")
        val encoded = java.net.URLEncoder.encode(fontstack, Charsets.UTF_8).replace("+", "%20")
        return glyphsTemplate
            .replace("{fontstack}", encoded)
            .replace("{range}", range)
    }

    private fun collectStacks(json: String, start: Int, into: MutableSet<List<String>>) {
        if (start >= json.length) return
        when (json[start]) {
            '[' -> {
                val end = matching(json, start, '[', ']') ?: return
                val body = json.substring(start + 1, end)
                val strings = Regex(""""((?:\\.|[^"\\])*)"""").findAll(body).map { unescape(it.groupValues[1]) }.toList()
                val nested = body.contains('[')
                if (!nested && strings.isNotEmpty() && strings.none { it in EXPRESSION_WORDS }) {
                    into += strings
                } else {
                    var cursor = start + 1
                    while (cursor < end) {
                        val next = json.indexOf('[', cursor)
                        if (next < 0 || next >= end) break
                        collectStacks(json, next, into)
                        cursor = (matching(json, next, '[', ']') ?: next) + 1
                    }
                }
            }
            '"' -> Unit
        }
    }

    private fun matching(json: String, start: Int, open: Char, close: Char): Int? {
        var depth = 0
        var inString = false
        var escape = false
        for (i in start until json.length) {
            val ch = json[i]
            if (inString) {
                when {
                    escape -> escape = false
                    ch == '\\' -> escape = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                open -> depth++
                close -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    private fun unescape(value: String): String = value.replace("\\\"", "\"").replace("\\\\", "\\")

    private val EXPRESSION_WORDS = setOf(
        "literal", "case", "match", "step", "get", "has", "concat", "format", "coalesce", "let", "var",
    )
}

private inline fun String.indexOfFirst(start: Int, predicate: (Char) -> Boolean): Int {
    for (i in start until length) if (predicate(this[i])) return i
    return -1
}
