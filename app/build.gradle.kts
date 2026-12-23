import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import org.gradle.api.GradleException
import org.gradle.api.artifacts.component.ModuleComponentIdentifier

plugins {
    kotlin("android")
    id("kotlinx-serialization")
    id("com.android.application")
}

dependencies {
    compileOnly(project(":hideapi"))

    implementation(project(":core"))
    implementation(project(":service"))
    implementation(project(":design"))
    implementation(project(":common"))

    implementation(libs.kotlin.coroutine)
    implementation(libs.kotlin.serialization.json)
    implementation(libs.androidx.core)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.coordinator)
    implementation(libs.androidx.recyclerview)
    implementation(libs.google.material)
    implementation(libs.androidx.activity.ktx)

    // QR scanner: CameraX preview + ZXing decoder (no ML Kit, no Play services).
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    // Companion remote-control (clashctl): agent server, controller client, TLS, QR.
    implementation(libs.nanohttpd)
    implementation(libs.okhttp)
    implementation(libs.bouncycastle.pkix)
    implementation(libs.zxing.core)

    testImplementation("junit:junit:4.13.2")
    testImplementation(kotlin("test"))
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}

android {
    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    defaultConfig {
        // The tag a release APK is built from (release.yml runs on tags), so the updater can
        // tell 0.1.5-beta.3 from 0.1.5: betas keep the version name. Empty in local builds.
        val releaseTag = System.getenv("GITHUB_REF_NAME").orEmpty()
            .takeIf { System.getenv("GITHUB_REF_TYPE") == "tag" && Regex("""v\d+\.\d+\.\d+(-[0-9A-Za-z.]+)?""").matches(it) }
            .orEmpty()
        buildConfigField("String", "RELEASE_TAG", "\"$releaseTag\"")
    }

    packaging {
        resources {
            // BouncyCastle ships these in all three (bcpkix/bcutil/bcprov) multi-release jars.
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
            excludes += "META-INF/BCKEY.SF"
            excludes += "META-INF/BCKEY.DSA"
            // Picnic (post-quantum signature) constant tables, ~1.1 MB. We only use
            // BouncyCastle to mint the Companion X.509 certificate.
            excludes += "org/bouncycastle/pqc/crypto/picnic/**"
        }
        jniLibs {
            // Compressed native libs, extracted at install. From minSdk 23 AGP stores them
            // uncompressed (loaded straight from the APK): since 0.2.0 libclash.so took 77 MB
            // of the arm64 APK instead of 25 MB, and the APK grew from 47 to 100 MB.
            // Ported from ClashFest 1.4.1 (0f068a27).
            useLegacyPackaging = true
        }
    }
}

tasks.getByName("clean", type = Delete::class) {
    delete(file("release"))
}

// ── Bundled geo databases (supply-chain hardened) ───────────────────────────
// The geoip/geosite databases are seeded into the APK at build time. To keep the
// build reproducible and tamper-evident we PIN the source to an immutable
// meta-rules-dat commit (jsdelivr @<sha> serves that exact tree; the mutable
// @release / latest tags are deliberately NOT used) and VERIFY the SHA-256 of
// every downloaded file against a committed expected hash. A mismatch fails the
// build — a poisoned mirror can never bake a substituted database into a release.
//
// Bump procedure: pick a newer meta-rules-dat `release` commit, update
// geoFilesPin + the five geoFileHashes, done. Runtime geo stays fresh regardless
// via mihomo's own geox-url auto-update (ServiceStore.seedDefaultGeoMirrors) —
// this pinned copy is only the first-run seed.
val geoFilesDownloadDir = "src/main/assets"
val geoFilesPin = "e4a385ed1f568454631491aabfa59766e1c896d7" // meta-rules-dat @release, 2026-07-10
val geoFileSources = mapOf(
    "geoip.metadb" to "geoip.metadb",
    "geoip.dat" to "geoip.dat",
    "geosite.dat" to "geosite.dat",
    // country.mmdb is deliberately NOT bundled: mihomo opens whichever of
    // Country.mmdb / geoip.metadb it lists first (constant/path.go MMDB()), so
    // shipping both only added 4 MB of a database that was never read.
    "ASN.mmdb" to "GeoLite2-ASN.mmdb",
)
val geoFileHashes = mapOf(
    "geoip.metadb" to "bf2357a1ae88c8bb3251ccb454575b37a73b77db901de7374db379d14dbcaa91",
    "geoip.dat" to "83797719facc092e210f8f8e0e5e0b0bdfe06ac90a3a4a3d6a6ab2d781a917ae",
    "geosite.dat" to "cb77421b5ebe0b786d4bce7cb100c532b28ffc0e7b46d7181cd63139433f4526",
    "ASN.mmdb" to "08ee4281c0a53f4ea84adf556a183a9deb72c7721c8f0f10cb2662171c082ae1",
)

fun sha256Of(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    val bytes = digest.digest()
    val hex = "0123456789abcdef"
    val sb = StringBuilder(bytes.size * 2)
    for (b in bytes) {
        val v = b.toInt() and 0xff
        sb.append(hex[v ushr 4]).append(hex[v and 0x0f])
    }
    return sb.toString()
}

task("downloadGeoFiles") {
    doLast {
        geoFileSources.forEach { (outputFileName, sourceName) ->
            val expected = geoFileHashes[outputFileName]
                ?: throw GradleException("No pinned SHA-256 for $outputFileName")
            val outputPath = file("$geoFilesDownloadDir/$outputFileName")
            outputPath.parentFile.mkdirs()

            // Reuse an already-verified file so we don't re-download every build.
            if (outputPath.isFile && outputPath.length() > 0L && sha256Of(outputPath) == expected) {
                return@forEach
            }

            // Immutable, pinned sources only. jsdelivr first (fast CDN), GitHub raw at the
            // same commit as fallback — both serve the exact pinned tree, so a tamper on
            // either is caught by the hash check below.
            val urls = listOf(
                "https://cdn.jsdelivr.net/gh/MetaCubeX/meta-rules-dat@$geoFilesPin/$sourceName",
                "https://raw.githubusercontent.com/MetaCubeX/meta-rules-dat/$geoFilesPin/$sourceName",
            )
            var lastError: Exception? = null
            var downloaded = false
            for (url in urls) {
                try {
                    URL(url).openStream().use { input ->
                        Files.copy(input, outputPath.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }
                    downloaded = true
                    break
                } catch (e: Exception) {
                    lastError = e
                    println("WARN: $outputFileName failed from $url (${e.javaClass.simpleName}: ${e.message})")
                }
            }
            if (!downloaded) {
                throw GradleException(
                    "Could not download $outputFileName from the pinned meta-rules-dat commit. " +
                        "Last error: ${lastError?.message}"
                )
            }

            val actual = sha256Of(outputPath)
            if (actual != expected) {
                outputPath.delete()
                throw GradleException(
                    "SHA-256 mismatch for $outputFileName: expected $expected but got $actual. " +
                        "The pinned geo source was tampered with or the pin is stale — refusing to bundle it."
                )
            }
            println("$outputFileName verified (sha256=$actual) from pin $geoFilesPin")
        }
    }
}

afterEvaluate {
    // preBuild runs first for every variant and for both outputs. Hooking only assemble* left
    // `bundle*` (the Google Play .aab) without the databases on a clean CI checkout, so GEOIP /
    // GEOSITE rules failed on connect ("geosite.dat: no such file") for Play installs.
    tasks.named("preBuild") { dependsOn("downloadGeoFiles") }
}

tasks.getByName("clean", type = Delete::class) {
    delete(file(geoFilesDownloadDir))
}

// ── Third-party notices ─────────────────────────────────────────────────────
// The app carries the terms of everything it is made of in assets/licenses: its own LICENSE
// and NOTICE, and THIRD-PARTY-NOTICES.txt with the Java and Kotlin libraries, the Go modules
// of the core, the fonts, images, geo databases and root certificates (licenses/README.md).
// release.yml publishes the same file with the APKs.
val goNoticesFile = layout.buildDirectory.file("third-party-notices/go.txt")
val goNoticesTask = tasks.register<Exec>("goThirdPartyNotices") {
    description = "Write the third-party notices of the Go core with scripts/notices"
    // The patch series can change what the core is built from, so it goes first.
    dependsOn(":core:applyCorePatches")
    val golang = rootProject.file("core/src/foss/golang")
    inputs.files(fileTree(rootProject.file("scripts/notices")))
    inputs.files(
        golang.resolve("go.mod"),
        golang.resolve("go.sum"),
        rootProject.file("core/src/main/golang/go.mod"),
        rootProject.file("core/src/main/golang/go.sum"),
    )
    inputs.dir(rootProject.file("core/patches/mihomo"))
    inputs.property(
        "coreRevision",
        providers.exec {
            commandLine("git", "-C", golang.resolve("clash").absolutePath, "rev-parse", "HEAD")
        }.standardOutput.asText.map { it.trim() },
    )
    outputs.file(goNoticesFile)
    workingDir = rootProject.file("scripts/notices")
    // go run builds the tool for this machine; the tool sets GOOS and GOARCH for each platform.
    listOf("GOOS", "GOARCH", "GOARM", "GO386", "GOAMD64").forEach { environment.remove(it) }
    commandLine(
        "go", "run", ".", "-C", golang.absolutePath, "-name", "Mikan's core",
        "-platforms", "android/arm64 android/arm android/386 android/amd64",
        "-cgo", "1", "-tags", "foss,with_gvisor,cmfa", "-exclude", "cfa",
        "-o", goNoticesFile.get().asFile.absolutePath, "cfa/native",
    )
    doFirst { goNoticesFile.get().asFile.parentFile.mkdirs() }
}

androidComponents {
    onVariants { variant ->
        val notices = tasks.register<ThirdPartyNotices>(
            "generate${variant.name.replaceFirstChar { it.uppercase() }}ThirdPartyNotices",
        ) {
            description = "Write the licenses folder of the ${variant.name} APK"
            appName.set("Mikan")
            libraries(
                configurations.getByName("${variant.name}RuntimeClasspath").incoming.artifactView {
                    componentFilter { it is ModuleComponentIdentifier }
                }.artifacts,
            )
            licensesDirectory.set(rootProject.layout.projectDirectory.dir("licenses"))
            goNotices.set(goNoticesFile)
            dependsOn(goNoticesTask)
            sections.set(listOf("FONTS.txt", "IMAGES.txt", "DATA.txt", "CERTIFICATES.txt"))
            ownFiles.from(rootProject.file("LICENSE"), rootProject.file("NOTICE"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(notices, ThirdPartyNotices::outputDirectory)
    }
}
