import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.2.10"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10"
    id("org.jetbrains.compose") version "1.8.2"
}

// CI run number → every build installs as an update over the previous one.
val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
version = "1.0.$build"

kotlin {
    jvmToolchain(17)
}

// Where «Обновление приложения» looks (Updater.kt): CI's TITAN_UPDATES_URL, the bucket's
// https://storage.yandexcloud.net/<bucket>. Written into a resource of the app's jar, not passed
// as a jpackage -D option: `run` and the tests read the same value as the installed app, and it
// isn't a line of the installed app's .cfg that anything could change. Empty (a local build):
// this build has no updates.
val updatesUrl = providers.environmentVariable("TITAN_UPDATES_URL").map { it.trim() }.orElse("")
val updatesSource = tasks.register("updatesSource") {
    val url = updatesUrl
    val out = layout.buildDirectory.dir("generated/updates")
    inputs.property("url", url)
    outputs.dir(out)
    doLast {
        val value = url.get()
        if (value.isNotEmpty() && !Regex("https://[A-Za-z0-9.-]+(:[0-9]+)?(/[A-Za-z0-9._~/-]*)?").matches(value)) {
            throw GradleException("TITAN_UPDATES_URL is not an https:// address of the update bucket")
        }
        out.get().asFile.deleteRecursively()
        // Updater.SOURCE_RESOURCE
        out.get().file("com/titanvps/desktop/updates-url.txt").asFile.apply { parentFile.mkdirs() }.writeText(value)
    }
}
sourceSets.main { resources.srcDir(updatesSource) }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("com.squareup.okhttp3:okhttp:5.1.0")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("com.google.zxing:core:3.5.4")
    implementation("org.json:json:20250517")
    implementation("net.java.dev.jna:jna:5.17.0")
    implementation("net.java.dev.jna:jna-platform:5.17.0")

    // Plain JVM unit tests (the ping's rules, its config): gradlew -p desktop test, run in CI before packaging.
    testImplementation("junit:junit:4.13.2")
}

compose.desktop {
    application {
        mainClass = "com.titanvps.desktop.MainKt"
        // The start-up window (resources/common/splash.png), shown before the app has loaded.
        jvmArgs += listOf("-Dfile.encoding=UTF-8", "-splash:\$APPDIR/resources/splash.png")

        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi)
            packageName = "Titan VPS"
            packageVersion = version.toString()
            description = "Titan VPS"
            vendor = "Titan VPS"
            // xray.exe + geoip.dat/geosite.dat (downloaded in CI into resources/windows).
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            // jdk.localedata: Russian month names ("13 июля 2027", not "13 Jul 2027").
            modules("java.naming", "jdk.crypto.ec", "jdk.unsupported", "java.management", "jdk.localedata")
            windows {
                iconFile.set(project.file("icons/icon.ico"))
                menuGroup = "Titan VPS"
                shortcut = true
                dirChooser = false
                perUserInstall = true
                // Fixed, so a new installer upgrades the installed app.
                upgradeUuid = "6f3b2a8e-4c1d-4e57-9a0b-7d2e5c9f1a34"
            }
        }
    }
}
