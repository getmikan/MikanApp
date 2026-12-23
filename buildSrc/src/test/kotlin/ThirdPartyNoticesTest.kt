import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.gradle.api.GradleException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThirdPartyNoticesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val table = """
        # comment
        androidx.*          Apache-2.0.txt
        androidx.special    Apache-2.0.txt, special.txt   # a line of its own wins
        org.example         example.txt
    """.trimIndent()

    @Test
    fun rulesPickTheClosestGroup() {
        val rules = Notices.parseTable(table)
        assertEquals(listOf("Apache-2.0.txt"), Notices.rule(rules, "androidx.core")?.files)
        assertEquals(listOf("Apache-2.0.txt"), Notices.rule(rules, "androidx.camera.core")?.files)
        assertEquals(listOf("Apache-2.0.txt", "special.txt"), Notices.rule(rules, "androidx.special")?.files)
        assertEquals(listOf("example.txt"), Notices.rule(rules, "org.example")?.files)
        assertNull(Notices.rule(rules, "org.example.sub"))
        assertNull(Notices.rule(rules, "androidxfoo"))
    }

    @Test(expected = GradleException::class)
    fun aGroupNeedsAFile() {
        Notices.parseTable("org.example\n")
    }

    @Test
    fun licenseFileNames() {
        for (name in listOf("LICENSE", "META-INF/LICENSE.txt", "NOTICE", "okhttp3/internal/publicsuffix/NOTICE", "COPYING.LESSER", "MIT-LICENSE.md", "license")) {
            assertTrue(name, Notices.isLicenseFile(name))
        }
        for (name in listOf("org/bouncycastle/LICENSE.class", "LicenseChecker.class", "META-INF/MANIFEST.MF", "licenses.json", "notices.xml")) {
            assertFalse(name, Notices.isLicenseFile(name))
        }
    }

    @Test
    fun normalize() {
        assertEquals("Copyright\n\nterms", Notices.normalize("\r\nCopyright  \r\n\r\nterms\t\r\n\r\n"))
    }

    private fun zip(file: File, entries: Map<String, ByteArray>): File {
        ZipOutputStream(FileOutputStream(file)).use { out ->
            for ((name, bytes) in entries) {
                out.putNextEntry(ZipEntry(name))
                out.write(bytes)
                out.closeEntry()
            }
        }
        return file
    }

    private fun jarBytes(entries: Map<String, ByteArray>): ByteArray = zip(tmp.newFile(), entries).readBytes()

    @Test
    fun filesInsideAJarAndAnAar() {
        val aar = zip(
            tmp.root.resolve("lib.aar"),
            mapOf(
                "AndroidManifest.xml" to "<manifest/>".toByteArray(),
                "classes.jar" to jarBytes(
                    mapOf(
                        "META-INF/NOTICE" to "Notice of lib\r\n".toByteArray(),
                        "org/lib/LICENSE.class" to byteArrayOf(0xca.toByte(), 0xfe.toByte(), 0, 0),
                    ),
                ),
                "libs/inner.jar" to jarBytes(mapOf("LICENSE" to "binary\u0000".toByteArray())),
                "LICENSE.txt" to "License of lib\n".toByteArray(),
            ),
        )
        assertEquals(
            listOf("LICENSE.txt" to "License of lib", "classes.jar!/META-INF/NOTICE" to "Notice of lib"),
            Notices.embeddedFiles(aar),
        )
    }

    private fun licenses(): File {
        val dir = tmp.newFolder("licenses")
        dir.resolve(Notices.TABLE).writeText(table)
        dir.resolve("Apache-2.0.txt").writeText("Apache License\r\n")
        dir.resolve("special.txt").writeText("Special terms\n")
        dir.resolve("example.txt").writeText("Copyright example\n")
        return dir
    }

    @Test
    fun librariesSection() {
        val licenses = licenses()
        val apacheInside = zip(tmp.root.resolve("a.jar"), mapOf("META-INF/LICENSE" to "Apache License\n".toByteArray()))
        val notice = "Note that this data is under other terms.".toByteArray()
        val withNotice = zip(tmp.root.resolve("b.jar"), mapOf("data/NOTICE" to notice))
        val alsoWithNotice = zip(tmp.root.resolve("c.jar"), mapOf("NOTICE.txt" to notice))
        val text = Notices.librariesSection(
            listOf(
                Library("androidx.core", "core", "1.0", apacheInside),
                Library("org.example", "example", "2.0", withNotice),
                Library("androidx.special", "special", "3.0", alsoWithNotice),
                Library("androidx.core", "core", "1.0", apacheInside),
            ),
            licenses,
        )
        val rule = "-".repeat(80)
        for (want in listOf(
            "Java and Kotlin libraries\n",
            "\nandroidx.core:core 1.0 (Apache-2.0.txt)\nandroidx.special:special 3.0 (Apache-2.0.txt, special.txt)\norg.example:example 2.0 (example.txt)\n",
            "\n$rule\nApache-2.0.txt\n$rule\n\nApache License\n",
            "\n$rule\nexample.txt\n$rule\n\nCopyright example\n",
            "\n$rule\nandroidx.special:special 3.0, NOTICE.txt\norg.example:example 2.0, data/NOTICE\n$rule\n\nNote that this data is under other terms.\n",
        )) {
            assertTrue("the section lacks:\n$want\nin:\n$text", text.contains(want))
        }
        // The license inside androidx.core is its own license, already above.
        assertFalse(text, text.contains("META-INF/LICENSE"))
        assertEquals(text, 1, Regex("androidx.core:core 1.0").findAll(text).count())
    }

    @Test
    fun anUnknownGroupStops() {
        val licenses = licenses()
        val jar = zip(tmp.root.resolve("u.jar"), mapOf("a.txt" to "a".toByteArray()))
        try {
            Notices.librariesSection(
                listOf(Library("com.unknown", "lib", "1.0", jar), Library("org.example.sub", "lib", "2.0", jar)),
                licenses,
            )
            fail("no error for libraries without a license")
        } catch (e: GradleException) {
            assertTrue(e.message, e.message!!.contains("\n  com.unknown:lib 1.0\n  org.example.sub:lib 2.0\n"))
        }
    }

    @Test
    fun aMissingLicenseFileStops() {
        val licenses = licenses()
        licenses.resolve("special.txt").delete()
        try {
            Notices.librariesSection(emptyList(), licenses)
            fail("no error for a license file that is not there")
        } catch (e: GradleException) {
            assertTrue(e.message, e.message!!.contains("special.txt"))
        }
    }

    @Test
    fun document() {
        val text = Notices.document(
            "App",
            listOf("Java and Kotlin libraries\n===\n\nlist", "Third-party notices: App's core, Go modules\n===\n\ngo\n\n", "\r\nFonts\r\n===\r\n"),
        )
        assertTrue(text, text.startsWith("Third-party notices: App for Android\n"))
        assertTrue(text, text.contains("\n  Java and Kotlin libraries\n  App's core, Go modules\n  Fonts\n"))
        assertTrue(text, text.contains("\n\n\nThird-party notices: App's core, Go modules\n===\n\ngo\n\n\n\nFonts\n===\n"))
        assertTrue(text, text.endsWith("Fonts\n===\n"))
    }
}
