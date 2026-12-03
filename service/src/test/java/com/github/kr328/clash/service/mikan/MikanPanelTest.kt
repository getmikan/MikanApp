package com.github.kr328.clash.service.mikan

import com.github.kr328.clash.service.util.FetchHeadersFile
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MikanPanelTest {
    private fun dirWith(headers: Map<String, String>?): File {
        val dir = Files.createTempDirectory("mikan-panel").toFile()
        if (headers != null) {
            val body = headers.entries.joinToString(",", "{", "}") { (k, v) -> "\"$k\":\"$v\"" }
            File(dir, FetchHeadersFile.FILE_NAME).writeText(body)
        }
        return dir
    }

    @Test
    fun anyMikanHeaderNamesTheirPanel() {
        assertEquals(MikanPanel("1043.0f9e8d7c6b5a4932", null), MikanPanel.read(dirWith(mapOf("x-mikan-conn" to "1043.0f9e8d7c6b5a4932"))))
        assertEquals(MikanPanel(null, null), MikanPanel.read(dirWith(mapOf("x-mikan-groups" to "base64:e30="))))
        assertEquals(MikanPanel(null, null), MikanPanel.read(dirWith(mapOf("x-mikan-conn" to " ", "x-mikan-groups" to "base64:e30="))))
    }

    @Test
    fun anotherPanelOrNoDownloadIsNone() {
        assertNull(MikanPanel.read(dirWith(null)))
        // Every download keeps its Date: it names no panel.
        assertNull(MikanPanel.read(dirWith(mapOf("subscription-userinfo" to "upload=1; download=2", "date" to "Thu, 03 Dec 2026 09:58:12 GMT"))))
    }

    @Test
    fun theProfileKeepsTheTimeOfItsAnswer() {
        // The Go download keeps the answer's Date, or the start of the download, as IMF-fixdate.
        val dir = dirWith(mapOf("x-mikan-conn" to "1796256000123.0f9e8d7c6b5a4932", "date" to "Thu, 03 Dec 2026 09:58:12 GMT"))
        assertEquals(MikanPanel("1796256000123.0f9e8d7c6b5a4932", 1796291892L), MikanPanel.read(dir))
    }

    @Test
    fun aTimeOfAnotherFormIsNone() {
        for (date in listOf("", "Thu, 03 Dec 2026 09:58:12", "Thursday, 03-Dec-26 09:58:12 GMT", "2026-12-03T09:58:12Z", "1796291892", "Thu, 03 Dec 2026 09:58:12 GMT junk")) {
            assertNull(MikanPanel.read(dirWith(mapOf("x-mikan-conn" to "1.aaaaaaaaaaaaaaaa", "date" to date)))?.profileAtSeconds, date)
        }
    }

    @Test
    fun aNewDownloadIsReadAgain() {
        val dir = dirWith(mapOf("x-mikan-conn" to "1.aaaaaaaaaaaaaaaa", "date" to "Thu, 03 Dec 2026 09:58:12 GMT"))
        val file = File(dir, FetchHeadersFile.FILE_NAME)
        file.setLastModified(1_000_000L)
        assertEquals(MikanPanel("1.aaaaaaaaaaaaaaaa", 1796291892L), MikanPanel.read(dir))
        file.writeText("""{"x-mikan-conn":"2.bbbbbbbbbbbbbbbb","date":"Thu, 03 Dec 2026 10:00:07 GMT"}""")
        file.setLastModified(2_000_000L)
        assertEquals(MikanPanel("2.bbbbbbbbbbbbbbbb", 1796292007L), MikanPanel.read(dir))
    }
}
