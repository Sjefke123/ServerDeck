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

// Van de 36 MB aan pictogrammen gaan alleen de gebruikte mee. Gezocht in de gecompileerde code, dus er kan er geen ontbreken.
val allIcons: Configuration by configurations.creating
val usedIcons by tasks.registering(Jar::class) {
    val classes = tasks.compileKotlin.flatMap { it.destinationDirectory }; inputs.dir(classes)
    archiveBaseName.set("icons"); archiveVersion.set("")
    from({
        val name = Regex("androidx/compose/material/icons/[a-z/]+/\\w+Kt")
        val used = classes.get().asFile.walk().filter { it.extension == "class" }.flatMap { f -> name.findAll(f.readText(Charsets.ISO_8859_1)).map { it.value + ".class" } }.toSet()
        zipTree(allIcons.singleFile).matching { include(used) }
    })
}
dependencies {
    implementation(compose.desktop.currentOs)
    // Een installer krijgt alleen de onderdelen van zijn eigen systeem. De losse jar (-PallSystems) draait overal en krijgt ze allemaal.
    if (providers.gradleProperty("allSystems").isPresent) {
        runtimeOnly(compose.desktop.linux_x64); runtimeOnly(compose.desktop.linux_arm64); runtimeOnly(compose.desktop.windows_x64)
        runtimeOnly(compose.desktop.macos_x64); runtimeOnly(compose.desktop.macos_arm64)
    }
    implementation(compose.material3)
    compileOnly(compose.materialIconsExtended); allIcons("org.jetbrains.compose.material:material-icons-extended-desktop:1.7.3") { isTransitive = false }; runtimeOnly(files(tasks.named("usedIcons")))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.github.mwiede:jsch:0.2.20")
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    implementation("com.google.zxing:core:3.5.3")   // QR-code om een server op de telefoon te openen
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class) testImplementation(compose.uiTest) { exclude(group = "com.google.truth") }   // alleen voor tests: pagina's tekenen en aantikken
    testImplementation(kotlin("test"))
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

// Gedeeld met de Android-app: SSH, terminal, herkenning van apps, back-ups (één bron, geen kopieën)
sourceSets.main { kotlin.srcDirs("../shared/kotlin", "../shared/ui"); resources.srcDirs("../shared/resources", "../shared/assets") }

compose.desktop {
    application {
        mainClass = "nl.serverhub.desktop.MainKt"
        jvmArgs("-XX:G1PeriodicGCInterval=20000", "-XX:MaxHeapFreeRatio=30", "-XX:MinHeapFreeRatio=10")   // geheugen dat niet meer nodig is teruggeven aan de computer
        // Sneller opstarten, zie FastStart.kt. Niet op de Mac: daar mag een app zijn eigen map niet zomaar veranderen.
        if (!System.getProperty("os.name").startsWith("Mac")) "\$APPDIR/faststart-$appVersion.jsa".let { jvmArgs("-XX:SharedArchiveFile=$it", "-Dserverdeck.faststart=$it", "-Xlog:cds*=off") }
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

// Linux: de updater van versies tot en met 1.11.1 start de nieuwe versie met resten van het oude proces, en daar kan de echte starter niet mee
// overweg (de app kwam dan niet terug). bin/ServerDeck ruimt die resten op en start daarna bin/ServerDeck-app.
fun wrapLauncher(root: File) {
    val bin = root.resolve("bin/ServerDeck"); val app = root.resolve("bin/ServerDeck-app"); if (app.exists()) return
    check(bin.renameTo(app) && root.resolve("lib/app/ServerDeck.cfg").renameTo(root.resolve("lib/app/ServerDeck-app.cfg"))) { "Starter niet gevonden in $root" }
    bin.writeText("#!/bin/sh\nunset _JPACKAGE_LAUNCHER\nexec \"$(dirname \"$(readlink -f \"$0\")\")/ServerDeck-app\" \"$@\"\n"); bin.setExecutable(true, false)
}
val onLinux = System.getProperty("os.name").startsWith("Linux")
tasks.matching { onLinux && it.name == "createDistributable" }.configureEach { doLast { outputs.files.files.map { it.resolve("ServerDeck") }.filter { it.isDirectory }.forEach { wrapLauncher(it) } } }

// Het .deb-pakket staat in /opt, waar ServerDeck zelf niet mag schrijven: het pakket maakt het bestand voor sneller opstarten (FastStart.kt)
// na het installeren op de achtergrond, en ruimt het op bij verwijderen.
tasks.matching { it.name == "packageDeb" }.configureEach {
    doLast {
        fun sh(vararg c: String) = check(ProcessBuilder(*c).inheritIO().start().waitFor() == 0) { "Mislukt: ${c.joinToString(" ")}" }
        outputs.files.asFileTree.filter { it.extension == "deb" }.forEach { deb ->
            val dir = temporaryDir.resolve("deb").apply { deleteRecursively() }; sh("dpkg-deb", "-R", deb.path, dir.path); wrapLauncher(dir.resolve("opt/serverdeck"))
            fun add(script: String, case: String, line: String) = dir.resolve("DEBIAN/$script").let { f -> val t = f.readText(); check(case in t); f.writeText(t.replaceFirst(case, "$case\n$line\n")) }
            add("postinst", "configure)", "(setsid nohup /opt/serverdeck/bin/ServerDeck --prepare >/dev/null 2>&1 </dev/null &) || true")
            add("prerm", "remove|upgrade|deconfigure)", "rm -f /opt/serverdeck/lib/app/faststart-* || true")
            sh("dpkg-deb", "-Zxz", "--root-owner-group", "-b", dir.path, deb.path); dir.deleteRecursively()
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
