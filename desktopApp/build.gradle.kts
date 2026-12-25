import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

val targetOsProp = (findProperty("targetOs") as String?)?.lowercase()
val isWindowsTarget = targetOsProp == "windows" ||
    (targetOsProp == null && System.getProperty("os.name").orEmpty().lowercase().contains("win"))

kotlin {
    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        jvmMain.dependencies {
            implementation(project(":shared"))
            if (isWindowsTarget) {
                implementation(compose.desktop.windows_x64)
            } else {
                implementation(compose.desktop.currentOs)
            }
            implementation(libs.kotlinx.coroutines.swing)
        }
        jvmTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.junit)
        }
    }
}

compose.desktop {
    application {
        mainClass = "com.oneread.desktop.MainKt"

        nativeDistributions {
            if (isWindowsTarget) {
                targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            } else {
                targetFormats(TargetFormat.AppImage, TargetFormat.Deb)
            }

            packageName = "OneRead"
            packageVersion = "1.0.0"
            description = "ONE READ — Offline Personal Reader & Neural Audiobook Player"
            vendor = "ONE READ"

            modules(
                "java.sql",
                "java.naming",
                "java.management",
                "java.security.jgss",
                "java.net.http",
                "jdk.crypto.ec",
                "jdk.unsupported",
                "jdk.zipfs",
                "jdk.charsets",
                "jdk.localedata"
            )

            linux {
                packageName = "one-read"
                debMaintainer = "OneShadowAK@users.noreply.github.com"
                menuGroup = "Office;AudioVideo;"
                appCategory = "Office"
                val pngIcon = project.file("src/jvmMain/resources/icon.png")
                if (pngIcon.exists()) {
                    iconFile.set(pngIcon)
                }
            }

            windows {
                menuGroup = "ONE READ"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "5E28B1D6-48B5-4C0B-8A1E-8C24E1E1A901"
                val icoIcon = project.file("src/jvmMain/resources/icon.ico")
                if (icoIcon.exists()) {
                    iconFile.set(icoIcon)
                }
            }
        }
    }
}

val stagingWindowsDir = layout.buildDirectory.dir("distributions/windows-x64-portable-staging")

tasks.register("prepareWindowsPortableStaging") {
    dependsOn("jvmJar")
    doLast {
        val outDir = stagingWindowsDir.get().asFile
        outDir.deleteRecursively()
        val libDir = outDir.resolve("lib").apply { mkdirs() }

        val jvmRuntime = configurations.getByName("jvmRuntimeClasspath")
        val appJar = tasks.named<Jar>("jvmJar").get().archiveFile.get().asFile
        appJar.copyTo(libDir.resolve(appJar.name), overwrite = true)

        jvmRuntime.files.forEach { dep ->
            if (dep.isFile && dep.extension == "jar") {
                dep.copyTo(libDir.resolve(dep.name), overwrite = true)
            }
        }

        outDir.resolve("OneRead.bat").writeText(
            """
            @echo off
            setlocal
            set "APP_DIR=%~dp0"
            if exist "%APP_DIR%jre\bin\javaw.exe" (
              start "" "%APP_DIR%jre\bin\javaw.exe" -Xms128m -Xmx1024m -cp "%APP_DIR%lib\*" com.oneread.desktop.MainKt %*
              exit /b 0
            )
            where javaw >nul 2>&1
            if %ERRORLEVEL%==0 (
              start "" javaw -Xms128m -Xmx1024m -cp "%APP_DIR%lib\*" com.oneread.desktop.MainKt %*
              exit /b 0
            )
            where java >nul 2>&1
            if %ERRORLEVEL%==0 (
              java -Xms128m -Xmx1024m -cp "%APP_DIR%lib\*" com.oneread.desktop.MainKt %*
              exit /b 0
            )
            echo ONE READ requires Java 17 or newer on Windows x64, or a bundled jre\ directory.
            pause
            exit /b 1
            """.trimIndent().replace("\n", "\r\n")
        )

        outDir.resolve("README-WINDOWS.txt").writeText(
            """
            ONE READ — Windows x64 Portable Distribution (v1.0.0)
            Tagline: Read Your Way. Listen Naturally.

            1. Ensure Java 17+ (64-bit) is installed, or place a Windows x64 JRE under .\jre\
            2. Double-click OneRead.bat to launch the application.
            3. App data, library, voice models, and SQLite database are stored in %LOCALAPPDATA%\ONE READ\
            4. To build a native Windows .exe / .msi installer with bundled JVM directly on Windows x64, run:
               gradlew.bat :desktopApp:packageExe :desktopApp:packageMsi
            """.trimIndent().replace("\n", "\r\n")
        )
    }
}

tasks.register<Zip>("packageWindowsPortable") {
    dependsOn("prepareWindowsPortableStaging")
    from(stagingWindowsDir)
    archiveFileName.set("OneRead-1.0.0-windows-x64-portable.zip")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
}
