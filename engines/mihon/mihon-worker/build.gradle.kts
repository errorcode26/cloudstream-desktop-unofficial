plugins {
    kotlin("jvm")
}

dependencies {
    implementation(project(":mihon-ipc"))
    implementation(project(":mihon-compat"))
    implementation(project(":mihon-runtime"))

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation("org.slf4j:slf4j-api:2.0.16")
    implementation("ch.qos.logback:logback-classic:1.5.12")
    implementation("org.bouncycastle:bcprov-jdk18on:1.80")

    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
}

val syncWorkerLibs by tasks.registering(Sync::class) {
    from(configurations.runtimeClasspath)
    from(tasks.named("jar"))
    into(layout.buildDirectory.dir("mihon-worker-libs"))
}

tasks.withType<Test> {
    useJUnitPlatform()
}
