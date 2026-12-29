import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    kotlinOptions.jvmTarget = "17"
}

dependencies {
    implementation(project(":core"))
    implementation(project(":protocol-meshtastic"))
    implementation(project(":protocol-meshcore"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.foundation)
    implementation(compose.runtime)
    implementation(compose.ui)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("com.fazecast:jSerialComm:2.11.0")
    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

compose.desktop {
    application {
        mainClass = "app.ridgelink.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Deb)
            packageName = "Ridgelink"
            packageVersion = "0.5.0"
            description = "Ridgelink desktop mesh-radio client"
            vendor = "Notoryx"
            copyright = "Copyright 2026 Notoryx. GPL-3.0-or-later."
            licenseFile.set(rootProject.file("LICENSE"))
            modules("java.instrument", "java.management", "java.naming", "java.net.http", "jdk.unsupported")
            linux {
                packageName = "ridgelink"
                debMaintainer = "Notoryx"
                menuGroup = "Network"
                appCategory = "Network"
            }
            windows {
                menuGroup = "Ridgelink"
                upgradeUuid = "8f3c2a11-6d4e-4b90-9c21-7a1e5d8b0f44"
                dirChooser = true
                shortcut = true
            }
            macOS {
                bundleID = "app.ridgelink.desktop"
                dockName = "Ridgelink"
                // Apple packaging rejects a leading 0 in the bundle version.
                packageVersion = "1.0.5"
                dmgPackageVersion = "1.0.5"
            }
        }
    }
}

tasks.test {
    useJUnitPlatform()
}

tasks.register("webCheck") {
    group = "verification"
    description = "Run the static web client protocol tests"
    doLast {
        val web = rootProject.file("web")
        exec {
            workingDir = web
            commandLine("node", "--test", "tests/protocol.test.mjs")
        }
    }
}
