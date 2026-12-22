import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.nio.file.FileSystems
import java.nio.file.Files

plugins {
    kotlin("jvm") version "2.0.21"
    kotlin("plugin.serialization") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
    id("org.jetbrains.compose") version "1.7.3"
}

// Zelfde versienummer als de Android-app
val appVersion = Regex("versionName = \"([^\"]+)\"").find(file("../android/app/build.gradle.kts").readText())!!.groupValues[1]
group = "nl.serverhub"
version = appVersion

dependencies {
    implementation(compose.desktop.currentOs)
    // natives voor alle drie de besturingssystemen in één uber-jar
    runtimeOnly(compose.desktop.linux_x64); runtimeOnly(compose.desktop.linux_arm64); runtimeOnly(compose.desktop.windows_x64)
    runtimeOnly(compose.desktop.macos_x64); runtimeOnly(compose.desktop.macos_arm64)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.github.mwiede:jsch:0.2.20")
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    testImplementation(kotlin("test"))
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

// Gedeelde kern (SSH, terminal-emulator, serverdata, parsers) komt uit het Android-project: één bron, geen kopieën.
val sharedFiles = listOf(
    "model/Models.kt", "storage/HubJson.kt", "serverapi/ApiModels.kt", "serverapi/HubBackend.kt", "serverapi/AuditStore.kt",
    "ssh/Vt.kt", "ssh/Cron.kt", "ssh/SshParsers.kt", "ssh/SshExec.kt", "ssh/SshBackend.kt", "ssh/SshSession.kt", "ssh/Keys.kt",
    "appmanager/KnownApps.kt", "appmanager/AppCatalog.kt", "monitoring/AlertEvaluator.kt", "monitoring/Snapshot.kt", "monitoring/MetricsHistory.kt",
    "diagnostics/ErrorSink.kt", "security/ConfigBackupCodec.kt", "backup/ConfigSnapshot.kt", "backup/DriveSync.kt",
)
val syncShared by tasks.registering(Sync::class) {
    from("../android/app/src/main/java/nl/serverhub/app") { include(sharedFiles) }
    into(layout.buildDirectory.dir("shared/nl/serverhub/app"))
}
sourceSets.main { kotlin.srcDir(layout.buildDirectory.dir("shared")) }
tasks.named("compileKotlin") { dependsOn(syncShared) }

compose.desktop {
    application {
        mainClass = "nl.serverhub.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "ServerDeck"
            packageVersion = appVersion
            description = "ServerDeck: manage your Debian server over SSH"
            vendor = "ServerDeck"
            modules("java.sql", "jdk.unsupported", "java.net.http", "jdk.httpserver", "java.naming", "jdk.crypto.ec")
            linux { shortcut = true; menuGroup = "Utility"; iconFile.set(project.file("icons/icon.png")) }
            windows { perUserInstall = true; menu = true; shortcut = true; menuGroup = "ServerDeck"; upgradeUuid = "6b3f8a52-9c1e-4c0a-9b6e-2d4f7a1c5e10" }
            macOS { bundleID = "nl.serverhub.desktop" }
        }
    }
}

// Handtekeningen van ondertekende libraries (BouncyCastle) horen niet in de samengevoegde jar: achteraf verwijderen (platformonafhankelijk).
tasks.matching { it.name.startsWith("packageUberJarFor") }.configureEach {
    doLast {
        outputs.files.files.filter { it.extension == "jar" }.forEach { jar ->
            FileSystems.newFileSystem(jar.toPath(), null as ClassLoader?).use { fs ->
                Files.list(fs.getPath("/META-INF")).use { it.toList() }
                    .filter { p -> p.fileName.toString().let { n -> listOf(".SF", ".DSA", ".RSA", ".EC").any { n.endsWith(it) } } }
                    .forEach { Files.delete(it) }
            }
        }
    }
}

tasks.test { useJUnitPlatform() }

// versienummer meegeven aan de app (voor de update-knop)
tasks.processResources {
    val v = appVersion; inputs.property("version", v)
    doLast { destinationDir.resolve("version.txt").writeText(v) }
}
