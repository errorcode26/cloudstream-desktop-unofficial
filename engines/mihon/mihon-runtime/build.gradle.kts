plugins {
    kotlin("jvm")
    alias(libs.plugins.kotlin.serialization)
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        freeCompilerArgs.add("-Xcontext-parameters")
    }
}

dependencies {
    implementation(project(":mihon-ipc"))
    implementation(project(":mihon-compat"))

    implementation("com.github.Suwayomi:android-jar:1.0.0")

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json-okio:1.6.3")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-protobuf:1.6.3")
    implementation("io.github.pdvrieze.xmlutil:core:1.0.2")
    implementation("io.github.pdvrieze.xmlutil:serialization-jvm:1.0.2")

    implementation("io.insert-koin:koin-core:4.0.4")
    implementation("com.github.null2264:injekt-koin:ee267b2e27")
    implementation("io.github.oshai:kotlin-logging-jvm:7.0.3")
    implementation("org.slf4j:slf4j-api:2.0.16")

    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("com.squareup.okhttp3:logging-interceptor:5.5.1")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:5.5.1")
    implementation("com.squareup.okhttp3:okhttp-brotli:5.5.1")
    implementation("com.squareup.okhttp3:okhttp-zstd:5.5.1")
    implementation("com.squareup.okio:okio:3.10.2")

    implementation("io.reactivex:rxjava:1.3.8")
    implementation("org.jsoup:jsoup:1.19.1")
    implementation("com.github.gpanther:java-nat-sort:natural-comparator-1.1")
    implementation("io.github.reactivecircus.cache4k:cache4k:0.14.0")

    implementation("org.ow2.asm:asm:9.11.1")
    implementation("de.femtopedia.dex2jar:dex-translator:2.4.39")
    implementation("de.femtopedia.dex2jar:dex-tools:2.4.39")
    implementation("net.dongliu:apk-parser:2.6.10")
    implementation("org.bouncycastle:bcprov-jdk18on:1.80")

    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation("com.squareup.okhttp3:mockwebserver:5.3.2")
}

tasks.withType<Test> {
    useJUnitPlatform()
}
