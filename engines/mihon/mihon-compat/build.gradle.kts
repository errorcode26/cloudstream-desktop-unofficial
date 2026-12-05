plugins {
    `java-library`
    kotlin("jvm")
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    api("com.github.Suwayomi:android-jar:1.0.0")

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-protobuf:1.6.3")

    implementation("io.insert-koin:koin-core:4.0.4")
    implementation("io.github.oshai:kotlin-logging-jvm:7.0.3")
    implementation("org.slf4j:slf4j-api:2.0.16")

    implementation("io.reactivex:rxjava:1.3.8")
    implementation("org.jsoup:jsoup:1.19.1")
    implementation("com.fasterxml.jackson.core:jackson-annotations:2.18.3")
    implementation("xmlpull:xmlpull:1.1.3.4a")
    implementation("androidx.annotation:annotation:1.9.1")

    implementation("de.femtopedia.dex2jar:dex-translator:2.4.39")
    implementation("de.femtopedia.dex2jar:dex-tools:2.4.39")
    implementation("net.dongliu:apk-parser:2.6.10")
    implementation("com.android.tools.build:apksig:8.9.1")
    implementation("com.github.Aliucord:axml:ed26565eb0")

    implementation("org.graalvm.polyglot:polyglot:24.1.2")
    implementation("org.graalvm.polyglot:js-community:24.1.2")

    implementation("com.russhwolf:multiplatform-settings-jvm:1.3.0")
    implementation("com.russhwolf:multiplatform-settings-serialization-jvm:1.3.0")

    implementation("com.ibm.icu:icu4j:76.1")

    implementation("com.twelvemonkeys.common:common-lang:3.12.0")
    implementation("com.twelvemonkeys.common:common-io:3.12.0")
    implementation("com.twelvemonkeys.common:common-image:3.12.0")
    implementation("com.twelvemonkeys.imageio:imageio-core:3.12.0")
    implementation("com.twelvemonkeys.imageio:imageio-metadata:3.12.0")
    implementation("com.twelvemonkeys.imageio:imageio-jpeg:3.12.0")
    implementation("com.twelvemonkeys.imageio:imageio-webp:3.12.0")
    implementation("com.github.usefulness:webp-imageio:0.11.0")

    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.withType<Test> {
    useJUnitPlatform()
}
