plugins {
    kotlin("jvm") version "2.3.20"
    id("org.jetbrains.compose") version "1.11.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.20"
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile> {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("dev.chrisbanes.haze:haze:1.3.1")
}

compose.desktop {
    application {
        mainClass = "spike.mpv.MainKt"
        jvmArgs += listOf(
            "-Xms64m",
            "-Xmx256m",
            "-XX:+UseG1GC",
            "-Djava.library.path=${projectDir.resolve("native").absolutePath}",
        )
    }
}
