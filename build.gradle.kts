import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.1.0"
    id("org.jetbrains.compose") version "1.7.3"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.0"
}

group = "com.clotube"
version = "1.0.0"

kotlin {
    jvmToolchain(21)
}

repositories {
    mavenCentral()
    google()
    maven("https://maven.pkg.jetbrains.space/public/p/compose/dev")
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.8.0")
    implementation("io.coil-kt.coil3:coil-compose:3.0.4")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.4")
    implementation("com.google.api-client:google-api-client:2.7.0")
    implementation("com.google.oauth-client:google-oauth-client-jetty:1.36.0")
    implementation("com.google.apis:google-api-services-drive:v3-rev20241027-2.0.0")
    implementation("com.google.apis:google-api-services-oauth2:v2-rev20200213-2.0.0")
    implementation("com.google.http-client:google-http-client-gson:1.45.0")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation("uk.co.caprica:vlcj:4.8.3")
    implementation("net.java.dev.jna:jna-jpms:5.14.0")
    implementation("net.java.dev.jna:jna-platform-jpms:5.14.0")
    testImplementation(kotlin("test"))
}

compose.desktop {
    application {
        mainClass = "com.clotube.desktop.MainKt"

        // Production-bounded G1GC & Direct3D 11 hardware presentation flags
        jvmArgs += listOf(
            "-XX:+UseG1GC",
            "-Xms256m",
            "-Xmx960m",                           // Hard ceiling preventing 2 GB RAM sawtooth spikes
            "-XX:MaxGCPauseMillis=15",
            "-XX:InitiatingHeapOccupancyPercent=40",
            "-XX:G1ReservePercent=15",
            "-XX:G1PeriodicGCInterval=3000",      // Periodically uncommits idle heap pages back to Windows OS
            "-Dskiko.renderApi=DIRECT3D",
            "-Dskiko.vsync.enabled=true",
            "-Dskiko.direct3d.waitVsync=true",
            "-Dcompose.interop.blending=false",
            "-Djava.net.preferIPv4Stack=true",
            "-Dsun.awt.noerasebackground=true"
        )

        nativeDistributions {
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi
            )
            packageName = "Clotube"
            packageVersion = "2.4.0"
            description = "Clotube OTT Cloud Media Client for Google Drive"
            copyright = "© 2026 Clotube. All rights reserved."
            vendor = "Clotube"
            includeAllModules = true

            // Bundles 64-bit VLC runtime into %LOCALAPPDATA%\Clotube\app\resources\ if present
            if (project.file("package-resources").exists()) {
                appResourcesRootDir.set(project.layout.projectDirectory.dir("package-resources"))
            }

            windows {
                menuGroup = "Clotube"
                perUserInstall = true             // Clean install into AppData without requiring UAC admin elevation
                dirChooser = true                 // Permits custom destination directory selection
                shortcut = true                   // Generates Start Menu and Desktop shortcuts
                upgradeUuid = "a6873bc0-9c17-4f62-b924-f7b5878d65a2" // Must remain identical across releases

                val iconFileObj = if (project.file("src/main/resources/app_icon.ico").exists()) {
                    project.file("src/main/resources/app_icon.ico")
                } else {
                    project.file("src/main/resources/ic_clotube.ico")
                }
                iconFile.set(iconFileObj)
            }
        }
    }
}

tasks.withType<ProcessResources> {
    exclude("**/client_secrets*.json")
    exclude("**/client_secrets*.bak")
}

val isolatedTestAppDataDir = layout.buildDirectory.dir("test-appdata")
tasks.withType<Test>().configureEach {
    val dir = isolatedTestAppDataDir.get().asFile
    environment("APPDATA", dir.absolutePath)
    doFirst {
        dir.deleteRecursively()
        dir.mkdirs()
    }
}
