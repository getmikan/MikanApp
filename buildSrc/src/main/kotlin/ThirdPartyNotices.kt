import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.artifacts.ArtifactCollection
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedArtifactResult
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/**
 * Writes the licenses folder the app carries in its assets (assets/licenses in the APK): the
 * app's own LICENSE and NOTICE, and THIRD-PARTY-NOTICES.txt with the terms of what else the app
 * is made of: the Java and Kotlin libraries of the variant, the Go modules of the core (written
 * by scripts/notices) and the fonts, images, data and certificates whose sections are kept in
 * the licenses folder of the repository (licenses/README.md).
 *
 * The license of a library is looked up by its Maven group in licenses/android-libraries.txt,
 * and a library whose group is not there stops the build, so that a new dependency does not
 * ship without its terms. The license and notice files a library carries inside its jar or aar,
 * which Android packaging leaves out of the APK, are added as they are.
 */
abstract class ThirdPartyNotices : DefaultTask() {
    /** The app's name, for the headings. */
    @get:Input
    abstract val appName: Property<String>

    /** The artifacts of the variant's runtime classpath (see [libraries]). */
    @get:Internal
    abstract val artifacts: SetProperty<ResolvedArtifactResult>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val artifactFiles: ConfigurableFileCollection

    /** The licenses folder of the repository. */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val licensesDirectory: DirectoryProperty

    /** The notices of the Go core, as scripts/notices writes them. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val goNotices: RegularFileProperty

    /** Files of the licenses folder that are sections of their own, in this order. */
    @get:Input
    abstract val sections: ListProperty<String>

    /** The app's own license and notice files, copied next to the notices. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val ownFiles: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    /** Takes the libraries from [collection]; artifacts that do not come from a repository are left out. */
    fun libraries(collection: ArtifactCollection) {
        artifacts.set(collection.resolvedArtifacts)
        artifactFiles.from(collection.artifactFiles)
    }

    @TaskAction
    fun write() {
        val libraries = artifacts.get().mapNotNull { artifact ->
            (artifact.id.componentIdentifier as? ModuleComponentIdentifier)?.let {
                Library(it.group, it.module, it.version, artifact.file)
            }
        }
        val licenses = licensesDirectory.get().asFile
        val text = Notices.document(
            appName.get(),
            listOf(Notices.librariesSection(libraries, licenses), goNotices.get().asFile.readText()) +
                sections.get().map { licenses.resolve(it).readText() },
        )
        val out = outputDirectory.get().asFile
        out.deleteRecursively()
        val dir = out.resolve("licenses")
        dir.mkdirs()
        dir.resolve("THIRD-PARTY-NOTICES.txt").writeText(text)
        ownFiles.files.forEach { it.copyTo(dir.resolve(it.name)) }
    }
}

/** A library of the app: its Maven coordinates and its jar or aar. */
data class Library(val group: String, val name: String, val version: String, val file: File) {
    val coordinates: String get() = "$group:$name $version"
}

/** The text of THIRD-PARTY-NOTICES.txt, apart from Gradle so that it can be tested. */
object Notices {
    const val TABLE = "android-libraries.txt"

    private const val RULE = "================================================================================"
    private const val LINE = "--------------------------------------------------------------------------------"

    /**
     * The whole file: a heading and a list of the [sections], then the sections. A section's
     * title is its first line.
     */
    fun document(app: String, sections: List<String>): String {
        val parts = sections.map(::normalize).filter { it.isNotEmpty() }
        val b = StringBuilder()
        b.append("Third-party notices: $app for Android\n$RULE\n\n")
        b.append("$app is free software under the GNU General Public License, version 3,\n")
        b.append("whose text is in the LICENSE file next to this one; the NOTICE file next to\n")
        b.append("it credits the projects $app comes from. The app is also made of the work\n")
        b.append("of others, under the terms this file gives, in these sections:\n\n")
        for (part in parts) {
            b.append("  ").append(part.lineSequence().first().removePrefix("Third-party notices: ")).append('\n')
        }
        for (part in parts) {
            b.append("\n\n\n").append(part).append('\n')
        }
        return b.toString()
    }

    /**
     * The section on the Java and Kotlin libraries: each with the license files of its group in
     * [licenses]/[TABLE], their texts, then the license and notice files the libraries carry.
     */
    fun librariesSection(libraries: List<Library>, licenses: File): String {
        val rules = parseTable(licenses.resolve(TABLE).readText())
        val unknown = libraries.filter { rule(rules, it.group) == null }
        if (unknown.isNotEmpty()) {
            throw GradleException(
                "No license in licenses/$TABLE for the group of:\n  " +
                    unknown.map { it.coordinates }.distinct().sorted().joinToString("\n  ") +
                    "\nLook up the license of each, put its text in licenses/ when it is not there yet," +
                    " and add the group to licenses/$TABLE.",
            )
        }
        val texts = sortedMapOf<String, String>()
        for (name in rules.flatMap { it.files }.distinct()) {
            val file = licenses.resolve(name)
            if (!file.isFile) throw GradleException("licenses/$TABLE names $name, which is not in licenses/")
            texts[name] = normalize(file.readText())
        }
        val byCoordinates = libraries.groupBy { it.coordinates }.toSortedMap()
        val filesOf = byCoordinates.mapValues { (_, libs) -> rule(rules, libs.first().group)!!.files }
        val used = filesOf.values.flatten().toSortedSet()
        // A file inside a library that says no more than its license is left out; the same file
        // in several libraries is written once, under all of them.
        val carried = linkedMapOf<String, MutableList<String>>()
        for ((coordinates, libs) in byCoordinates) {
            val own = filesOf.getValue(coordinates).map { texts.getValue(it) }.toSet()
            for (lib in libs) {
                for ((path, text) in embeddedFiles(lib.file)) {
                    if (text !in own) carried.getOrPut(text) { mutableListOf() }.add("$coordinates, $path")
                }
            }
        }

        val b = StringBuilder()
        b.append("Java and Kotlin libraries\n$RULE\n\n")
        b.append("The app is built with the Java and Kotlin libraries listed below. Each is\n")
        b.append("listed with the files of its license, whose texts follow the list; the\n")
        b.append("license and notice files that come inside the libraries follow those.\n\n")
        for ((coordinates, files) in filesOf) {
            b.append(coordinates).append(" (").append(files.joinToString(", ")).append(")\n")
        }
        for (name in used) {
            b.append("\n\n$LINE\n$name\n$LINE\n\n").append(texts.getValue(name)).append('\n')
        }
        for ((text, where) in carried) {
            b.append("\n\n$LINE\n").append(where.distinct().joinToString("\n")).append("\n$LINE\n\n")
            b.append(text).append('\n')
        }
        return b.toString()
    }

    /** A line of the table: a Maven group, or one ending in .* for it and the groups under it, and its license files. */
    data class Rule(val group: String, val files: List<String>) {
        fun covers(g: String): Boolean =
            if (group.endsWith(".*")) group.removeSuffix(".*").let { g == it || g.startsWith("$it.") } else g == group
    }

    fun parseTable(text: String): List<Rule> =
        text.lineSequence().mapIndexedNotNull { i, raw ->
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) return@mapIndexedNotNull null
            val group = line.substringBefore(' ').substringBefore('\t')
            val files = line.removePrefix(group).split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (files.isEmpty()) throw GradleException("licenses/$TABLE, line ${i + 1}: no license file for $group")
            Rule(group, files)
        }.toList()

    /** The rule for a group: its own line, else the closest group above it. */
    fun rule(rules: List<Rule>, group: String): Rule? =
        rules.filter { it.covers(group) }.maxByOrNull { if (it.group.endsWith(".*")) it.group.length - 2 else Int.MAX_VALUE }

    // Names of license and notice files: LICENSE, LICENSE.txt, NOTICE, COPYING, MIT-LICENSE and
    // the like, as scripts/notices finds them in Go modules; files with these extensions hold
    // code or data, not terms.
    private val licenseName =
        Regex("""(?i)^(?:(?:un)?licen[cs]e|copying|copyright|notice)(?:[-_. ].*)?$|^[a-z0-9]+[-_]licen[cs]e(?:\.[a-z0-9]+)?$""")
    private val codeExtensions = setOf(
        "class", "dex", "jar", "kotlin_module", "kt", "java", "go", "c", "h", "cc", "cpp", "js", "ts", "json", "xml",
        "html", "htm", "css", "properties", "proto", "so", "png", "jpg", "webp", "svg", "gz", "zip", "bin",
    )

    fun isLicenseFile(path: String): Boolean {
        val name = path.substringAfterLast('/')
        return licenseName.matches(name) && name.substringAfterLast('.', "").lowercase() !in codeExtensions
    }

    /** The license and notice files inside a jar or aar, and inside the jars of an aar, by path. */
    fun embeddedFiles(file: File): List<Pair<String, String>> {
        val found = mutableListOf<Pair<String, String>>()
        ZipFile(file).use { zip ->
            for (entry in zip.entries()) {
                when {
                    entry.isDirectory -> {}
                    entry.name.endsWith(".jar") -> zip.getInputStream(entry).use { scanJar("${entry.name}!/", it, found) }
                    isLicenseFile(entry.name) -> zip.getInputStream(entry).use { text(it) }?.let { found += entry.name to it }
                }
            }
        }
        return found.sortedBy { it.first }
    }

    private fun scanJar(prefix: String, input: InputStream, found: MutableList<Pair<String, String>>) {
        val jar = ZipInputStream(input)
        while (true) {
            val entry = jar.nextEntry ?: break
            if (!entry.isDirectory && isLicenseFile(entry.name)) text(jar)?.let { found += "$prefix${entry.name}" to it }
        }
    }

    // The text of a file, or null for an empty or binary one.
    private fun text(input: InputStream): String? {
        val bytes = input.readBytes()
        if (bytes.any { it == 0.toByte() }) return null
        return normalize(String(bytes, Charsets.UTF_8)).ifEmpty { null }
    }

    /** LF line ends, no blank space at line ends and no blank lines around the text. */
    fun normalize(text: String): String =
        text.replace("\r\n", "\n").replace('\r', '\n').lines().joinToString("\n") { it.trimEnd(' ', '\t') }.trim('\n')
}
