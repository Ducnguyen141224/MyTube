package com.mytube.tv.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class StringsParityTest {
    private fun parseStrings(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val map = linkedMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i)
            val name = el.attributes.getNamedItem("name").nodeValue
            map[name] = el.textContent ?: ""
        }
        return map
    }

    private fun extractPlaceholders(value: String): Set<String> =
        Regex("\\{[a-zA-Z0-9_]+\\}").findAll(value).map { it.value }.toSet()

    @Test
    fun `values and values-vi strings xml have exact key and placeholder parity`() {
        val enFile = File("src/main/res/values/strings.xml")
        val viFile = File("src/main/res/values-vi/strings.xml")
        assertTrue("Missing en strings.xml at ${enFile.absolutePath}", enFile.exists())
        assertTrue("Missing vi strings.xml at ${viFile.absolutePath}", viFile.exists())

        val en = parseStrings(enFile) - "app_name"
        val vi = parseStrings(viFile) - "app_name"
        assertEquals("Key count mismatch", en.size, vi.size)
        assertEquals("Key set mismatch", en.keys, vi.keys)
        assertTrue("Expected > 1000 localized keys", en.size >= 1000)

        for ((k, enVal) in en) {
            val viVal = vi[k]!!
            assertTrue("Empty en value for $k", enVal.isNotBlank())
            assertTrue("Empty vi value for $k", viVal.isNotBlank())
            assertEquals("Placeholder mismatch for $k", extractPlaceholders(enVal), extractPlaceholders(viVal))
        }
    }

    @Test
    fun `formatTemplate substitutes indexed placeholders cleanly`() {
        assertEquals(
            "Skipped 15 s",
            TvStrings.formatTemplate("Skipped {0} s", arrayOf(15)),
        )
        assertEquals(
            "3 / 10",
            TvStrings.formatTemplate("{0} / {1}", arrayOf(3, 10)),
        )
    }
}
