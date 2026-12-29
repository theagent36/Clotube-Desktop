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
            "-Xms96m",
            "-Xmx768m",                           // Headroom for 4K frames while capping runaway heap growth
            "-XX:MinHeapFreeRatio=15",
            "-XX:MaxHeapFreeRatio=30",            // Aggressively return idle heap regions back to Windows OS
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
            packageVersion = "3.0.0"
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

// Ensure jpackage MSI retains headless Java launchers (javaw.exe/java.exe) inside runtime/bin
// so Clotube's decoupled Watch Party Chat Server can spawn a true OS-enforced -Xmx<capMB>m child JVM.
tasks.matching { it.name == "createRuntimeImage" }.configureEach {
    doLast {
        val runtimeBin = layout.buildDirectory.dir("compose/tmp/main/runtime/bin").get().asFile
        if (!runtimeBin.exists()) return@doLast
        val jdkLauncher = javaToolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(21))
        }.get()
        val jdkBin = jdkLauncher.metadata.installationPath.dir("bin").asFile
        val isWin = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
        val binaries = if (isWin) listOf("javaw.exe", "java.exe") else listOf("java")
        binaries.forEach { name ->
            val src = jdkBin.resolve(name)
            val dst = runtimeBin.resolve(name)
            if (src.exists() && !dst.exists()) {
                src.copyTo(dst, overwrite = true)
                dst.setExecutable(true)
                logger.lifecycle("Bundled $name into MSI runtime image for Watch Party Chat Server child JVM.")
            }
        }
    }
}

// Strip msidbDialogAttributesMinimize (0x2) from MSI wizard dialogs to prevent the
// Windows Installer minimize/restore off-screen positioning glitch.
tasks.matching { it.name == "packageMsi" }.configureEach {
    doLast {
        if (!System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) return@doLast
        val msiDir = layout.buildDirectory.dir("compose/binaries/main/msi").get().asFile
        val msiFile = msiDir.listFiles()
            ?.filter { it.isFile && it.name.equals("Clotube-${compose.desktop.application.nativeDistributions.packageVersion}.msi", ignoreCase = true) }
            ?.maxByOrNull { it.lastModified() }
            ?: return@doLast

        val tempScript = layout.buildDirectory.file("tmp/patch-msi-nominimize.ps1").get().asFile
        tempScript.parentFile.mkdirs()
        tempScript.writeText(
            """
            param([Parameter(Mandatory=${'$'}true)][string]${'$'}MsiPath)
            ${'$'}ErrorActionPreference = 'Stop'
            ${'$'}wi = New-Object -ComObject WindowsInstaller.Installer
            ${'$'}db = ${'$'}wi.OpenDatabase(${'$'}MsiPath, 1)
            ${'$'}sel = ${'$'}db.OpenView("SELECT Dialog, Attributes FROM Dialog")
            ${'$'}sel.Execute()
            ${'$'}updates = @()
            while (${'$'}rec = ${'$'}sel.Fetch()) {
                ${'$'}name = ${'$'}rec.StringData(1)
                ${'$'}attrs = ${'$'}rec.IntegerData(2)
                if ((${'$'}attrs -band 2) -ne 0) {
                    ${'$'}updates += [PSCustomObject]@{ Name = ${'$'}name; NewAttrs = (${'$'}attrs -band (-bnot 2)) }
                }
                [void][System.Runtime.InteropServices.Marshal]::ReleaseComObject(${'$'}rec)
            }
            ${'$'}sel.Close()
            [void][System.Runtime.InteropServices.Marshal]::ReleaseComObject(${'$'}sel)
            foreach (${'$'}u in ${'$'}updates) {
                ${'$'}safeName = ${'$'}u.Name.Replace("'", "''")
                ${'$'}upd = ${'$'}db.OpenView("UPDATE Dialog SET Attributes = ${'$'}(${'$'}u.NewAttrs) WHERE Dialog = '${'$'}safeName'")
                ${'$'}upd.Execute()
                ${'$'}upd.Close()
                [void][System.Runtime.InteropServices.Marshal]::ReleaseComObject(${'$'}upd)
            }
            ${'$'}db.Commit()
            [void][System.Runtime.InteropServices.Marshal]::ReleaseComObject(${'$'}db)
            [void][System.Runtime.InteropServices.Marshal]::ReleaseComObject(${'$'}wi)
            [GC]::Collect()
            [GC]::WaitForPendingFinalizers()
            Write-Output "Patched NoMinimize on ${'$'}(${'$'}updates.Count) MSI dialog(s): ${'$'}MsiPath"
            """.trimIndent(),
            Charsets.UTF_8
        )

        try {
            val proc = ProcessBuilder(
                "powershell.exe",
                "-NoProfile",
                "-NonInteractive",
                "-ExecutionPolicy", "Bypass",
                "-File", tempScript.absolutePath,
                "-MsiPath", msiFile.absolutePath
            )
                .redirectErrorStream(true)
                .start()
            val output = proc.inputStream.bufferedReader().use { it.readText() }
            val exitCode = proc.waitFor()
            logger.lifecycle(output.trim())
            if (exitCode != 0) {
                throw GradleException("Failed to strip Minimize flag from MSI Dialog table (exit=$exitCode):\n$output")
            }
        } finally {
            tempScript.delete()
        }
    }
}
