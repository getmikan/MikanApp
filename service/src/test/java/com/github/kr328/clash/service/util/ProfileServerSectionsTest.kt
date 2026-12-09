package com.github.kr328.clash.service.util

import java.io.File
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalEncodingApi::class)
class ProfileServerSectionsTest {
    private fun header(json: String) = "base64:" + Base64.Default.encode(json.encodeToByteArray())

    private val fast = """{"v":1,"main":"VPN","sections":[{"id":3,"name":"Быстрые","group":"Быстрые","proxies":["a"]}]}"""

    @Test
    fun sectionsComeFromTheLastDownload() {
        val read = ProfileServerSections.read(fetchHeadersDir(mapOf("x-mikan-sections" to header(fast))))!!
        assertEquals("VPN", read.mainFor("Быстрые"))
        assertEquals("Быстрые", read.sectionOf("Быстрые")?.name)
    }

    @Test
    fun noSectionsNoSnapshotOrAnotherPanel() {
        assertNull(ProfileServerSections.read(fetchHeadersDir(null)))
        assertNull(ProfileServerSections.read(fetchHeadersDir(mapOf("x-mikan-groups" to header("""{"v":1,"groups":[]}""")))))
        assertNull(ProfileServerSections.read(fetchHeadersDir(mapOf("x-mikan-sections" to header("""{"v":1,"main":"VPN","sections":[]}""")))))
        assertNull(ProfileServerSections.read(fetchHeadersDir(mapOf("x-mikan-sections" to header(fast.replace("\"v\":1", "\"v\":2"))))))
    }

    @Test
    fun aNewDownloadIsReadAgain() {
        val dir = fetchHeadersDir(mapOf("x-mikan-sections" to header(fast)))
        val file = File(dir, FetchHeadersFile.FILE_NAME)
        file.setLastModified(1_000_000L)
        assertEquals("Быстрые", ProfileServerSections.read(dir)?.sections?.single()?.name)
        file.writeText("""{"x-mikan-sections":"${header(fast.replace("\"name\":\"Быстрые\"", "\"name\":\"Игры\""))}"}""")
        file.setLastModified(2_000_000L)
        assertEquals("Игры", ProfileServerSections.read(dir)?.sections?.single()?.name)
    }
}
