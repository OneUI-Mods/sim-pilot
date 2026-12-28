package dev.simpilot

import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class LocalizationTest {
    private val locales =
        mapOf(
            "values" to "en",
            "values-ja" to "ja",
            "values-ko" to "ko",
            "values-zh-rCN" to "zh-CN",
            "values-zh-rTW" to "zh-TW",
            "values-ru" to "ru",
            "values-pt-rBR" to "pt-BR",
            "values-in" to "id",
            "values-tr" to "tr",
            "values-es" to "es",
        )
    private val androidNamespace = "http://schemas.android.com/apk/res/android"

    private fun elements(path: String, tag: String): List<Element> {
        val nodes =
            DocumentBuilderFactory.newInstance()
                .apply { isNamespaceAware = true }
                .newDocumentBuilder()
                .parse(File("src/main/$path"))
                .getElementsByTagName(tag)
        return List(nodes.length) { nodes.item(it) as Element }
    }

    @Test
    fun manifestExposesAllSupportedLocales() {
        val app = elements("AndroidManifest.xml", "application").single()
        assertEquals("@xml/locales_config", app.getAttributeNS(androidNamespace, "localeConfig"))
        val configured =
            elements("res/xml/locales_config.xml", "locale").map {
                it.getAttributeNS(androidNamespace, "name")
            }
        assertEquals(locales.values.sorted(), configured.sorted())
    }

    @Test
    fun everyLocaleHasTheSameKeysAndFormatArguments() {
        val specifier = Regex("""%(\d+)\$(?:\.\d+)?([dsf])|%%""")
        val strings = locales.mapValues { (directory, tag) ->
            val entries = elements("res/$directory/strings.xml", "string")
            val formats = entries.associate { entry ->
                val key = entry.getAttribute("name")
                val text = entry.textContent

                val matches = specifier.findAll(text).toList()
                // 引数の順序が言語ごとに変わっても、番号と型を保ったまま整形できることを確認する。
                val args: List<Any> =
                    matches
                        .filter { it.value != "%%" }
                        .associate { it.groupValues[1].toInt() to it.groupValues[2] }
                        .toSortedMap()
                        .values
                        .map {
                            when (it) {
                                "d" -> 1
                                "f" -> 1.5
                                else -> "SIM"
                            }
                        }
                val rendered = String.format(Locale.forLanguageTag(tag), text, *args.toTypedArray())
                assertTrue("$directory/$key", rendered.isNotBlank())
                key to matches.map { it.value }.sorted()
            }
            assertEquals(directory, entries.size, formats.size)
            formats
        }
        val base = strings.getValue("values")
        for ((directory, formats) in strings) {
            assertEquals(directory, base.keys, formats.keys)
            base.forEach { (key, expected) ->
                assertEquals("$directory/$key", expected, formats.getValue(key))
            }
        }
    }
}
