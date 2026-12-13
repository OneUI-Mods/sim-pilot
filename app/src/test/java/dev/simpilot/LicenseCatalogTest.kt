package dev.simpilot

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseCatalogTest {
    @Test
    fun everyEntryHasItsOriginalLicense() {
        assertEquals(4, licenseEntries.map { it.id }.distinct().size)
        assertEquals("Proprietary", licenseEntries.single { it.isApp }.license)
        for (item in licenseEntries) {
            val text = File("src/main/assets/licenses", item.asset).readText()
            assertTrue(text.contains(item.license.substringBefore('-') + " License"))
        }
    }

    @Test
    fun searchUsesTitleLicenseAndCoordinates() {
        assertEquals(2, licenseEntries.count { it.matches("APACHE-2.0") })
        assertEquals(
            "NetMonster Core",
            licenseEntries.single { it.matches("netmonster:core") }.title,
        )
        assertEquals("MIT", licenseEntries.single { it.matches(" Provider ") }.license)
        assertTrue(licenseEntries.none { it.matches("unknown") })
    }
}
