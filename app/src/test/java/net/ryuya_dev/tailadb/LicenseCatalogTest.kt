package net.ryuya_dev.tailadb

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class LicenseCatalogTest {

    private fun read(name: String): String =
        File("build/generated/licenseAssets", name).takeIf { it.exists() }
            ?.readText() ?: File("src/main/assets", name).readText()

    @Test
    fun generatedEntriesMatchEveryComponentAndItsFullText() {
        val entries = parseLicenses("App", ::read)
        assertEquals(File("../LICENSE").readText(), entries.first().body)
        val rows = File("../third_party/components.tsv").readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
        rows.forEach { row ->
            val fields = row.split('\t')
            val entry = entries.single { "${it.id}:${it.version}" == fields[0] }
            assertEquals(fields[1], entry.license)
            assertEquals(File("../third_party", fields[2]).readText(), entry.body)
            assertTrue(entry.notice.contains(fields.last()))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMissingSectionHeadings() {
        parseLicenses("App") { "incomplete" }
    }

    @Test
    fun searchIncludesNameIdentifierAndLicense() {
        val item = LicenseEntry("org.example:service", "Client", "Apache-2.0", "text")
        assertTrue(item.matches(" client "))
        assertTrue(item.matches("EXAMPLE"))
        assertTrue(item.matches("apache"))
        assertTrue(!item.matches("text"))
    }

    @Test
    fun catalogReadsOnceAndRejectsChangesToTheSharedResult() {
        val catalog = LicenseCatalog()
        var reads = 0
        val entries = catalog.load("App") { name ->
            reads++
            read(name)
        }
        assertSame(entries, catalog.load("App") { error("再読み込み") })
        assertEquals(1, reads)
        assertThrows(UnsupportedOperationException::class.java) {
            (entries as MutableList<LicenseEntry>).clear()
        }
    }

    @Test
    fun normalizedSearchIncludesVersionButSkipsBodyAndNotice() {
        val first = LicenseEntry("org.example:service", "Client", "Apache-2.0", "hidden", "1.2-RC", "notice")
        val second = LicenseEntry("other:lib", "Other", "MIT", "Client")
        val entries = listOf(first, second)
        for (query in listOf("  EXAMPLE ", "CLiEnT", " aPaChE ", " 1.2-rc "))
            assertEquals(listOf(first), entries.search(query))
        assertSame(entries, entries.search("  "))
        assertTrue(entries.search("hidden").isEmpty())
        assertTrue(entries.search("notice").isEmpty())
    }
}
