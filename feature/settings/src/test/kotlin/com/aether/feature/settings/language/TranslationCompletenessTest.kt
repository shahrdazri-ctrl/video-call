package com.aether.feature.settings.language

import com.aether.core.database.prefs.AppLanguage
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.w3c.dom.Element

/** Every default (English) string and plural must exist, with the same positional arguments, in every shipped translation. */
class TranslationCompletenessTest {
    private val res = File("src/main/res")

    private data class Entry(val kind: String, val args: Set<String>, val quantities: Set<String>)

    private fun load(dir: String): Map<String, Entry> {
        val file = File(res, "$dir/strings.xml")
        assertTrue(file.isFile, "missing ${file.path}")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val root = doc.documentElement
        val out = LinkedHashMap<String, Entry>()
        val children = root.childNodes
        for (i in 0 until children.length) {
            val el = children.item(i) as? Element ?: continue
            if (el.getAttribute("translatable") == "false") continue
            val name = el.getAttribute("name")
            out[name] = when (el.tagName) {
                "string" -> Entry("string", args(el.textContent), emptySet())
                "plurals" -> {
                    val items = el.getElementsByTagName("item")
                    val quantities = (0 until items.length).map { (items.item(it) as Element).getAttribute("quantity") }.toSet()
                    val other = (0 until items.length).map { items.item(it) as Element }.first { it.getAttribute("quantity") == "other" }
                    Entry("plurals", args(other.textContent), quantities)
                }
                else -> continue
            }
        }
        return out
    }

    private fun args(text: String): Set<String> = ARG.findAll(text).map { it.value }.toSet()

    @TestFactory
    fun `every default key is translated with matching arguments`(): List<DynamicTest> {
        val english = load("values")
        assertTrue(english.size > 300, "default strings look truncated")
        return TRANSLATIONS.map { (dir, requiredQuantities) ->
            DynamicTest.dynamicTest(dir) {
                val translated = load(dir)
                val missing = english.keys - translated.keys
                val extra = translated.keys - english.keys
                assertEquals(emptySet<String>(), missing, "$dir is missing keys")
                assertEquals(emptySet<String>(), extra, "$dir has keys that no longer exist in English")
                english.forEach { (name, entry) ->
                    val other = translated.getValue(name)
                    assertEquals(entry.kind, other.kind, "$dir/$name changed type")
                    assertEquals(entry.args, other.args, "$dir/$name has different positional arguments")
                    if (entry.kind == "plurals") {
                        assertTrue(other.quantities.containsAll(requiredQuantities), "$dir/$name lacks quantities $requiredQuantities")
                    }
                }
            }
        }
    }

    @Test
    fun `default strings only use positional arguments`() {
        val file = File(res, "values/strings.xml").readText()
        assertTrue(!Regex("%[sd]").containsMatchIn(file), "use %1\$s / %1\$d so translators can reorder arguments")
    }

    @Test
    fun `locales config lists exactly the shipped languages`() {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "xml/locales_config.xml"))
        val locales = doc.getElementsByTagName("locale")
        val tags = (0 until locales.length).map { (locales.item(it) as Element).getAttribute("android:name") }.toSet()
        assertEquals(setOf("fa"), tags)
        tags.forEach { tag -> assertTrue(File(res, "values-$tag/strings.xml").isFile, "no translation for $tag") }
        // Keep checking the archived language packs even though the APK only offers Persian.
        AppLanguage.entries.filter { it != AppLanguage.English }.forEach { language ->
            assertTrue(File(res, "values-${language.tag}/strings.xml").isFile, "no translation for ${language.tag}")
        }
    }

    private companion object {
        val ARG = Regex("%\\d\\$[sd]")
        val TRANSLATIONS = mapOf(
            "values-fa" to setOf("one", "other"),
            "values-es" to setOf("one", "other"),
            "values-fr" to setOf("one", "other"),
            "values-hi" to setOf("one", "other"),
            "values-ar" to setOf("zero", "one", "two", "few", "many", "other"),
        )
    }
}
