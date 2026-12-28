package net.ryuya_dev.tailadb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** [AppLanguages] の 10 言語定義と選択インデックス判定のユニットテスト。 */
class AppLanguagesTest {
    @Test
    fun labelsAndTagsCoverSystemDefaultAndAllTenLanguages() {
        val labels = AppLanguages.buildLabels("System language")
        assertArrayEquals(
            arrayOf(
                "System language",
                "English",
                "日本語",
                "한국어",
                "简体中文",
                "繁體中文",
                "Русский",
                "Português (Brasil)",
                "Bahasa Indonesia",
                "Türkçe",
                "Español",
            ),
            labels,
        )
        val expectedTags =
            listOf("", "en", "ja", "ko", "zh-CN", "zh-TW", "ru", "pt-BR", "id", "tr", "es")
        for (index in expectedTags.indices) {
            assertEquals(expectedTags[index], AppLanguages.tagForIndex(index))
        }
        assertEquals("", AppLanguages.tagForIndex(-1))
        assertEquals("", AppLanguages.tagForIndex(99))
    }

    @Test
    fun selectedIndexResolvesAllLocalesIncludingIndonesianLegacyCode() {
        assertEquals(0, AppLanguages.selectedIndex(null))
        assertEquals(0, AppLanguages.selectedIndex(""))
        assertEquals(1, AppLanguages.selectedIndex("en"))
        assertEquals(1, AppLanguages.selectedIndex("en-US,ja"))
        assertEquals(2, AppLanguages.selectedIndex("ja-JP"))
        assertEquals(3, AppLanguages.selectedIndex("ko-KR"))
        assertEquals(4, AppLanguages.selectedIndex("zh-CN"))
        assertEquals(4, AppLanguages.selectedIndex("zh-Hans-CN"))
        assertEquals(5, AppLanguages.selectedIndex("zh-TW"))
        assertEquals(5, AppLanguages.selectedIndex("zh-Hant-TW"))
        assertEquals(6, AppLanguages.selectedIndex("ru-RU"))
        assertEquals(7, AppLanguages.selectedIndex("pt-BR"))
        assertEquals(7, AppLanguages.selectedIndex("pt"))
        // インドネシア語は "id" と旧コード "in" の両方が同じインデックスに解決されること。
        assertEquals(8, AppLanguages.selectedIndex("id"))
        assertEquals(8, AppLanguages.selectedIndex("id-ID"))
        assertEquals(8, AppLanguages.selectedIndex("in"))
        assertEquals(8, AppLanguages.selectedIndex("in-ID"))
        assertEquals(8, AppLanguages.selectedIndex("in_ID"))
        assertEquals(9, AppLanguages.selectedIndex("tr-TR"))
        assertEquals(10, AppLanguages.selectedIndex("es-ES"))
        assertEquals(0, AppLanguages.selectedIndex("fr-FR"))
    }
}
