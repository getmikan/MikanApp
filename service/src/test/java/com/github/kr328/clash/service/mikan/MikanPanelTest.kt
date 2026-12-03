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
        assertEquals(MikanPanel("1043.0f9e8d7c6b5a4932"), MikanPanel.read(dirWith(mapOf("x-mikan-conn" to "1043.0f9e8d7c6b5a4932"))))
        assertEquals(MikanPanel(null), MikanPanel.read(dirWith(mapOf("x-mikan-groups" to "base64:e30="))))
        assertEquals(MikanPanel(null), MikanPanel.read(dirWith(mapOf("x-mikan-conn" to " ", "x-mikan-groups" to "base64:e30="))))
    }

    @Test
    fun anotherPanelOrNoDownloadIsNone() {
        assertNull(MikanPanel.read(dirWith(null)))
        assertNull(MikanPanel.read(dirWith(mapOf("subscription-userinfo" to "upload=1; download=2"))))
    }

    @Test
    fun aNewDownloadIsReadAgain() {
        val dir = dirWith(mapOf("x-mikan-conn" to "1.aaaaaaaaaaaaaaaa"))
        val file = File(dir, FetchHeadersFile.FILE_NAME)
        file.setLastModified(1_000_000L)
        assertEquals("1.aaaaaaaaaaaaaaaa", MikanPanel.read(dir)?.connVersion)
        file.writeText("""{"x-mikan-conn":"2.bbbbbbbbbbbbbbbb"}""")
        file.setLastModified(2_000_000L)
        assertEquals("2.bbbbbbbbbbbbbbbb", MikanPanel.read(dir)?.connVersion)
    }
}
