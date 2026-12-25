import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

plugins {
    kotlin("jvm")
    id("org.jetbrains.compose") version "1.11.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.20"
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile> {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        freeCompilerArgs.add("-Xannotation-default-target=param-property")
    }
}

configurations.all {
    exclude(group = "org.slf4j", module = "slf4j-simple")
    // Override the library module's strict constraint — desktop-app is pure JVM
    // and needs a newer jackson version to handle Kotlin 2.x @Metadata in plugins.
    resolutionStrategy.force("com.fasterxml.jackson.module:jackson-module-kotlin:2.18.3")
    resolutionStrategy.force("com.fasterxml.jackson.core:jackson-databind:2.18.3")
    resolutionStrategy.force("com.fasterxml.jackson.core:jackson-core:2.18.3")
    resolutionStrategy.force("com.fasterxml.jackson.core:jackson-annotations:2.18.3")
}

dependencies {
    // CloudStream Library (KMP, JVM target)
    // Contains: MainAPI, extractors, metaproviders, WebViewResolver (JVM actual), etc.
    implementation(project(":library"))
    implementation(libs.kotlinx.serialization.json)

    // ASM Bytecode Scanner
    implementation("org.ow2.asm:asm:9.6")
    implementation("org.ow2.asm:asm-tree:9.6")

    // Android Stubs
    implementation(project(":android-stubs"))

    implementation(project(":plugin-runtime"))
    implementation(project(":mihon-ipc"))
    implementation(project(":player-abstraction"))
    implementation(project(":common"))

    // HTTP
    implementation(libs.nicehttp)
    implementation(libs.newpipeextractor)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:4.12.0")

    // JSON
    implementation("com.google.code.gson:gson:2.11.0") // Required for plugins using JsonParser.parseString (matches Android app)
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin:2.18.3")
    implementation(kotlin("reflect")) // Required for Jackson to deserialize plugin Kotlin data classes
    implementation("org.json:json:20240303") // Required for plugins using org.json (natively included on Android)

    // Coroutines (swing provides Dispatchers.Main on desktop JVM)
    val coroutinesVersion = "1.10.2"
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:$coroutinesVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:$coroutinesVersion")

    // Desktop counterpart of Android's WebView system (now native CDP).
    // Android's built-in AES-GCM crypto is not available on desktop JVM.
    implementation("org.bouncycastle:bcprov-jdk18on:1.77")
    implementation("org.conscrypt:conscrypt-openjdk-uber:2.5.2")

    // JNA for MPV
    implementation("net.java.dev.jna:jna:5.14.0")
    implementation("net.java.dev.jna:jna-platform:5.14.0")

    // Compose Desktop UI
    implementation(compose.desktop.currentOs)
    implementation(compose.material3) // material3 already includes core icons
    implementation(compose.materialIconsExtended)
    implementation(compose.ui)
    implementation(compose.foundation)
    implementation("dev.chrisbanes.haze:haze:1.3.1")

    // Decompose Navigation
    implementation(libs.decompose)
    implementation(libs.decompose.extensions.compose)

    // Image loading
    implementation("io.coil-kt.coil3:coil-compose:3.0.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.0")
    implementation("io.coil-kt.coil3:coil-svg:3.0.0")

    // Logging
    implementation(libs.slf4j.api)
    implementation(libs.logback.classic)

    testImplementation(kotlin("test"))
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.uiTest)
    testImplementation("com.squareup.okhttp3:mockwebserver:5.3.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:$coroutinesVersion")

    // SQLDelight
    implementation(libs.sqldelight.sqlite.driver)
    implementation(libs.sqldelight.coroutines.extensions)
}

val buildOsName = System.getProperty("os.name").lowercase()
val isWindowsHost = buildOsName.contains("win")
val isLinuxHost = buildOsName.contains("nux") || buildOsName.contains("nix")
val hostResourceOsDir = when {
    isWindowsHost -> "windows"
    buildOsName.contains("mac") -> "macos"
    else -> "linux"
}

// Single Source of Truth for application versioning
val resolvedAppVersion: String = (project.findProperty("APP_VERSION") ?: rootProject.findProperty("APP_VERSION"))
    ?.toString()?.trim()?.takeIf { it.isNotBlank() }
    ?: "0.0.0-dev"

val rawNumeric = resolvedAppVersion.removePrefix("v").substringBefore('-').filter { c -> c.isDigit() || c == '.' }
val semverParts = rawNumeric.split('.').filter { it.isNotBlank() }
val msiSemver = when (semverParts.size) {
    0 -> "0.0.0"
    1 -> "${semverParts[0]}.0.0"
    2 -> "${semverParts[0]}.${semverParts[1]}.0"
    else -> "${semverParts[0]}.${semverParts[1]}.${semverParts[2]}"
}
val numericVersion4Part = (semverParts + listOf("0", "0", "0", "0")).take(4).joinToString(".")
project.version = msiSemver

val mihonWorkerLibsDir = project(":mihon-worker").layout.buildDirectory.dir("mihon-worker-libs")

// Compose Desktop application configuration
compose.desktop {
    application {
        mainClass = "com.lagradost.cloudstream3.desktop.MainKt"
        jvmArgs +=
            listOf(
                "-Xms64m",
                "-Xmx512m",
                "-XX:+UseG1GC",
                "-XX:+ExplicitGCInvokesConcurrent",
                "-XX:MaxGCPauseMillis=50",
                "-XX:G1PeriodicGCInterval=60000",
                "-XX:MinHeapFreeRatio=20",
                "-XX:MaxHeapFreeRatio=40",
                "-XX:CICompilerCount=2",
                "-Djava.net.preferIPv6Addresses=true",
                "-Djava.library.path=\$APPDIR/resources/jni",
                "-Djna.library.path=\$APPDIR/resources/mpv${File.pathSeparator}\$APPDIR/resources/jni",
                "-Dcloudstream.version=$resolvedAppVersion",
                "-Dfile.encoding=UTF-8",
            )
        buildTypes.release.proguard {
            // Dynamically loaded plugins invoke stdlib, coroutines, and library APIs omitted from static app call graphs.
            isEnabled.set(false)
        }

        nativeDistributions {
            val targetDistFormats = when {
                isWindowsHost -> arrayOf(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi)
                isLinuxHost -> arrayOf(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Deb)
                else -> arrayOf(org.jetbrains.compose.desktop.application.dsl.TargetFormat.Dmg)
            }
            targetFormats(*targetDistFormats)
            packageName = "CloudStream-Desktop"
            // jpackage STRICTLY requires version to be numeric (e.g. 0.1.5). Strip any -beta or -pre-alpha suffixes.
            packageVersion = msiSemver
            description = "CloudStream Desktop Client"
            vendor = "CloudStream"
            copyright = "Copyright (C) CloudStream"
            if (isWindowsHost) {
                licenseFile.set(project.file("../installer/LICENSE.rtf"))
            }
            includeAllModules = false
            val requiredModules = buildList {
                addAll(
                    listOf(
                        "java.base",
                        "java.desktop",
                        "java.instrument",
                        "java.logging",
                        "java.management",
                        "java.naming",
                        "java.net.http",
                        "java.prefs",
                        "java.scripting",
                        "java.sql",
                        "java.xml",
                        "jdk.dynalink",
                        "jdk.unsupported", // Required by JNA & Coroutines Unsafe
                        "jdk.crypto.ec", // Required for HTTPS
                        "jdk.crypto.cryptoki",
                        "jdk.management",
                        "jdk.charsets", // Required to decode some foreign websites
                        "jdk.zipfs", // Required by dex2jar for JAR generation
                        "java.compiler", // Required by Rhino JS compiler
                        "jdk.compiler", // Required by Rhino JS compiler
                        "jdk.localedata", // Required by Rhino JS Date functions
                    ),
                )
                if (isWindowsHost) {
                    add("jdk.crypto.mscapi") // Required on Windows for some HTTPS cert verifications
                }
            }
            modules(*requiredModules.toTypedArray())
            appResourcesRootDir.set(project.layout.projectDirectory.dir("appResources"))

            windows {
                iconFile.set(project.file("src/main/resources/app_icon.ico"))
                menuGroup = "CloudStream Desktop"
                upgradeUuid = "d7e9b04f-723a-4467-84df-fcf470c1ae02"
                shortcut = true // Creates a Desktop shortcut during install
                perUserInstall = false // Installs machine-wide in Program Files matching Inno Setup
                msiPackageVersion = msiSemver
            }

            linux {
                iconFile.set(project.file("src/main/resources/app_icon.png"))
                packageName = "cloudstream-desktop"
                debMaintainer = "cloudstream-desktop"
                menuGroup = "AudioVideo;Video"
            }
        }
    }
}

val buildLinuxSandboxNatives by tasks.registering {
    group = "build"
    description = "Compiles Linux native sandbox launcher and seccomp/connect preload guard."
    onlyIf { isLinuxHost }
    val scriptFile = project.file("src/main/cpp/linux/build_sandbox.sh")
    val launcherSrc = project.file("src/main/cpp/linux/sandbox_launcher.c")
    val preloadSrc = project.file("src/main/cpp/linux/sandbox_preload.c")
    val outLauncher = project.file("appResources/linux/bin/cs3-sandbox-launcher")
    val outPreload = project.file("appResources/linux/jni/libcs3_linux_sandbox.so")
    inputs.files(scriptFile, launcherSrc, preloadSrc)
    outputs.files(outLauncher, outPreload)

    doLast {
        val proc = ProcessBuilder("bash", scriptFile.absolutePath)
            .directory(scriptFile.parentFile)
            .apply {
                environment()["JAVA_HOME"] = org.gradle.internal.jvm.Jvm.current().javaHome.absolutePath
            }
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().readText()
        val code = proc.waitFor()
        if (code != 0) {
            throw GradleException("build_sandbox.sh failed ($code):\n$output")
        }
    }
}

val buildLinuxPlayerBridge by tasks.registering {
    group = "build"
    description = "Compiles Linux native WebKitGTK + X11 + mpv player bridge (libplayer_bridge.so)."
    onlyIf { isLinuxHost }
    val scriptFile = project.file("src/main/cpp/build_jni.sh")
    val commonSrc = project.file("src/main/cpp/common/mpv_core.cpp")
    val commonHdr = project.file("src/main/cpp/include/player_bridge_common.h")
    val linuxSrc = project.file("src/main/cpp/linux/surface_linux.cpp")
    val linuxGlSrc = project.file("src/main/cpp/linux/mpv_gl_render.cpp")
    val outSo = project.file("appResources/linux/jni/libplayer_bridge.so")
    inputs.files(scriptFile, commonSrc, commonHdr, linuxSrc, linuxGlSrc)
    outputs.file(outSo)

    doLast {
        val proc = ProcessBuilder("bash", scriptFile.absolutePath)
            .directory(scriptFile.parentFile)
            .apply {
                environment()["JAVA_HOME"] = org.gradle.internal.jvm.Jvm.current().javaHome.absolutePath
            }
            .redirectErrorStream(true)
            .start()
        val output = proc.inputStream.bufferedReader().readText()
        val code = proc.waitFor()
        if (code != 0) {
            throw GradleException("build_jni.sh failed ($code):\n$output")
        }
    }
}

tasks.matching { it.name == "prepareAppResources" }.configureEach {
    if (isLinuxHost) {
        dependsOn(buildLinuxSandboxNatives)
        dependsOn(buildLinuxPlayerBridge)
    }
}

tasks.matching { it.name == "run" }.configureEach {
    dependsOn(":mihon-worker:syncWorkerLibs")
    if (isLinuxHost) {
        dependsOn(buildLinuxSandboxNatives)
        dependsOn(buildLinuxPlayerBridge)
    }
    val runTask = this as JavaExec
    val mpvDir = project.file("appResources/$hostResourceOsDir/mpv").absolutePath
    val jniDir = project.file("appResources/$hostResourceOsDir/jni").absolutePath
    val runArgs = mutableListOf(
        "-Xms64m",
        "-Xmx512m",
        "-XX:+UseG1GC",
        "-XX:+ExplicitGCInvokesConcurrent",
        "-XX:MaxGCPauseMillis=50",
        "-XX:G1PeriodicGCInterval=60000",
        "-XX:MinHeapFreeRatio=20",
        "-XX:MaxHeapFreeRatio=40",
        "-XX:CICompilerCount=2",
        "-Djna.library.path=$mpvDir${File.pathSeparator}$jniDir",
        "-Djava.library.path=$jniDir",
        "-Dmihon.worker.libs.dir=${mihonWorkerLibsDir.get().asFile.absolutePath}",
        "-Dcloudstream.version=$resolvedAppVersion",
        "-Dfile.encoding=UTF-8",
    )
    if (isLinuxHost) {
        runArgs += "-Dcloudstream.linux.sandbox.dir=${project.file("appResources/linux").absolutePath}"
    }
    runTask.jvmArgs(*runArgs.toTypedArray())
}

val stageDevRuntime by tasks.registering {
    group = "application"
    description = "Stages runtime classpath, workspace JARs, and native resources into an isolated dev-runtime snapshot."
    val runTaskProvider = tasks.named<JavaExec>("run")
    dependsOn(":mihon-worker:syncWorkerLibs")
    dependsOn(tasks.named("jar"))
    dependsOn(configurations.named("runtimeClasspath"))
    if (isLinuxHost) {
        dependsOn(buildLinuxSandboxNatives)
        dependsOn(buildLinuxPlayerBridge)
    }

    val stageRootDir = project.layout.buildDirectory.dir("dev-runtime").get().asFile
    val workspaceRootCanonical = rootProject.projectDir.canonicalFile
    val sourceOsResourcesDir = project.file("appResources/$hostResourceOsDir")
    val sourceWorkerLibsDir = mihonWorkerLibsDir.get().asFile
    val javaExecutablePath = File(
        org.gradle.internal.jvm.Jvm.current().javaHome,
        if (isWindowsHost) "bin/java.exe" else "bin/java",
    ).absolutePath

    outputs.upToDateWhen { false }

    doLast {
        val runTask = runTaskProvider.get()
        val mainClassName = runTask.mainClass.get()
        val workspaceCpDir = File(stageRootDir, "workspace-cp")
        val resourcesStageDir = File(stageRootDir, "resources")
        workspaceCpDir.deleteRecursively()
        resourcesStageDir.deleteRecursively()
        workspaceCpDir.mkdirs()
        resourcesStageDir.mkdirs()

        fun copyTreePreservingExecutable(src: File, dst: File) {
            if (src.isDirectory) {
                dst.mkdirs()
                src.listFiles()?.forEach { child ->
                    copyTreePreservingExecutable(child, File(dst, child.name))
                }
            } else if (src.isFile) {
                dst.parentFile?.mkdirs()
                src.copyTo(dst, overwrite = true)
                if (src.canExecute()) {
                    dst.setExecutable(true, false)
                }
            }
        }

        if (sourceOsResourcesDir.isDirectory) {
            copyTreePreservingExecutable(sourceOsResourcesDir, resourcesStageDir)
        }
        File(resourcesStageDir, "mpv").mkdirs()
        if (sourceWorkerLibsDir.isDirectory) {
            copyTreePreservingExecutable(sourceWorkerLibsDir, File(resourcesStageDir, "mihon-worker-libs"))
        }

        val rootPrefix = workspaceRootCanonical.path.trimEnd(File.separatorChar) + File.separatorChar
        val classpathLines = mutableListOf<String>()
        runTask.classpath.files.forEachIndexed { idx, entry ->
            if (!entry.exists()) return@forEachIndexed
            val canonical = entry.canonicalFile
            if (canonical.path.startsWith(rootPrefix) || canonical == workspaceRootCanonical) {
                val stagedName = "${idx.toString().padStart(3, '0')}_${entry.name}"
                val stagedEntry = File(workspaceCpDir, stagedName)
                copyTreePreservingExecutable(canonical, stagedEntry)
                classpathLines += "@SNAPSHOT_DIR@/workspace-cp/$stagedName"
            } else {
                classpathLines += canonical.absolutePath
            }
        }
        File(stageRootDir, "classpath.lines").writeText(classpathLines.joinToString("\n") + "\n")

        val overriddenPrefixes = listOf(
            "-Djna.library.path=",
            "-Djava.library.path=",
            "-Dmihon.worker.libs.dir=",
            "-Dcloudstream.linux.sandbox.dir=",
            "-Dcompose.application.resources.dir=",
        )
        val filteredJvmArgs = runTask.jvmArgs.orEmpty()
            .filter { arg -> overriddenPrefixes.none { prefix -> arg.startsWith(prefix) } }
            .toMutableList()
        for ((k, v) in runTask.systemProperties) {
            val flagPrefix = "-D$k="
            if (overriddenPrefixes.none { flagPrefix.startsWith(it) } && filteredJvmArgs.none { it.startsWith(flagPrefix) }) {
                filteredJvmArgs += "-D$k=$v"
            }
        }
        filteredJvmArgs += "-Djna.library.path=@SNAPSHOT_DIR@/resources/mpv${File.pathSeparator}@SNAPSHOT_DIR@/resources/jni"
        filteredJvmArgs += "-Djava.library.path=@SNAPSHOT_DIR@/resources/jni"
        filteredJvmArgs += "-Dmihon.worker.libs.dir=@SNAPSHOT_DIR@/resources/mihon-worker-libs"
        filteredJvmArgs += "-Dcompose.application.resources.dir=@SNAPSHOT_DIR@/resources"
        if (isLinuxHost) {
            filteredJvmArgs += "-Dcloudstream.linux.sandbox.dir=@SNAPSHOT_DIR@/resources"
        }
        File(stageRootDir, "jvm-args.lines").writeText(filteredJvmArgs.joinToString("\n") + "\n")
        File(stageRootDir, "metadata.env").writeText(
            buildString {
                appendLine("JAVA_EXE=$javaExecutablePath")
                appendLine("MAIN_CLASS=$mainClassName")
            },
        )
    }
}

val generateInstallerVersion by tasks.registering {
    val versionFile = project.file("../installer/version.iss")
    inputs.property("appVersion", resolvedAppVersion)
    inputs.property("numericVersion", numericVersion4Part)
    outputs.file(versionFile)
    doLast {
        versionFile.writeText("#define AppVersion \"$resolvedAppVersion\"\n#define NumericVersion \"$numericVersion4Part\"\n")
    }
}

fun resolveBuildSecret(localPropertyKey: String, vararg candidates: String): String {
    val localFile = rootProject.file("local.properties")
    val fromLocal = if (localFile.exists()) {
        Properties().apply { localFile.inputStream().use { load(it) } }
            .getProperty(localPropertyKey)?.trim().orEmpty()
    } else {
        ""
    }
    if (fromLocal.isNotBlank()) return fromLocal

    for (name in candidates) {
        val fromProp = (project.findProperty(name) as? String)?.trim().orEmpty()
        if (fromProp.isNotBlank()) return fromProp
        val fromEnv = System.getenv(name)?.trim().orEmpty()
        if (fromEnv.isNotBlank()) return fromEnv
    }
    return ""
}

val resolvedAnilistClientId: String = resolveBuildSecret("anilist.key", "anilist.key", "ANILIST_KEY")
val resolvedAnilistClientSecret: String = resolveBuildSecret("anilist.secret", "anilist.secret", "ANILIST_SECRET")
val resolvedTmdbApiKey: String = resolveBuildSecret("tmdb.key", "tmdb.key", "TMDB_KEY")
val resolvedMalClientId: String = resolveBuildSecret("mal.key", "mal.key", "MAL_KEY")
val resolvedMalClientSecret: String = resolveBuildSecret("mal.secret", "mal.secret", "MAL_SECRET")
val resolvedSimklClientId: String = resolveBuildSecret("simkl.key", "simkl.key", "SIMKL_KEY")

val generateVersionProperties by tasks.registering {
    val propFile = project.layout.buildDirectory.file("generated/version-resources/version.properties")
    outputs.file(propFile)
    doLast {
        val f = propFile.get().asFile
        f.parentFile.mkdirs()
        f.writeText("app.version=$resolvedAppVersion\n")
    }
}

val generateTrackerProperties by tasks.registering {
    val propFile = project.layout.buildDirectory.file("generated/version-resources/tracker.properties")
    inputs.property("anilistClientId", resolvedAnilistClientId)
    inputs.property("anilistClientSecret", resolvedAnilistClientSecret)
    inputs.property("tmdbApiKey", resolvedTmdbApiKey)
    inputs.property("malClientId", resolvedMalClientId)
    inputs.property("malClientSecret", resolvedMalClientSecret)
    inputs.property("simklClientId", resolvedSimklClientId)
    outputs.file(propFile)
    doLast {
        val f = propFile.get().asFile
        f.parentFile.mkdirs()
        f.writeText(
            buildString {
                appendLine("anilist.client_id=$resolvedAnilistClientId")
                appendLine("anilist.client_secret=$resolvedAnilistClientSecret")
                appendLine("tmdb.api_key=$resolvedTmdbApiKey")
                appendLine("mal.client_id=$resolvedMalClientId")
                appendLine("mal.client_secret=$resolvedMalClientSecret")
                appendLine("simkl.client_id=$resolvedSimklClientId")
            },
        )
    }
}

sourceSets {
    named("main") {
        resources.srcDir(project.layout.buildDirectory.dir("generated/version-resources"))
    }
}

val referencedStyleBadges: Set<String> by lazy {
    val badgePngRegex = Regex(""""([a-z0-9-]+\.png)"""")
    val jsPngRegex = Regex("""badge:\s*'([a-z0-9-]+\.png)'""")
    val extractorFile = file("src/main/kotlin/com/lagradost/cloudstream3/desktop/ui/badges/StreamTechTagExtractor.kt")
    val playerJsFile = file("src/main/resources/player-ui/player.js")
    buildSet {
        if (extractorFile.isFile) {
            badgePngRegex.findAll(extractorFile.readText()).forEach { add(it.groupValues[1]) }
        }
        if (playerJsFile.isFile) {
            jsPngRegex.findAll(playerJsFile.readText()).forEach { add(it.groupValues[1]) }
        }
    }
}

tasks.named<org.gradle.language.jvm.tasks.ProcessResources>("processResources") {
    dependsOn(generateInstallerVersion, generateVersionProperties, generateTrackerProperties)
    inputs.property("referencedStyleBadges", referencedStyleBadges.sorted())
    exclude { details ->
        val rel = details.relativePath.pathString.replace('\\', '/')
        when {
            rel == "badges/Badges-Black-White" -> false
            rel.startsWith("badges/Badges-Black-White/") ->
                !details.isDirectory && details.file.name !in referencedStyleBadges
            rel.startsWith("badges/Badges-") -> true
            else -> false
        }
    }
}

fun copyExecutableIfChanged(src: File, dst: File, executable: Boolean = false) {
    if (src.isFile && (!dst.isFile || dst.length() != src.length())) {
        src.copyTo(dst, overwrite = true)
    }
    if (executable && dst.isFile) {
        dst.setExecutable(true, false)
    }
}

fun injectWorkerExecutables(runtimeBinDir: File) {
    val javaHome = org.gradle.internal.jvm.Jvm.current().javaHome
    if (isWindowsHost) {
        if (!runtimeBinDir.exists()) runtimeBinDir.mkdirs()
        val srcJavawExe = File(javaHome, "bin/javaw.exe").takeIf { it.exists() }
            ?: File(javaHome, "bin/java.exe")
        copyExecutableIfChanged(srcJavawExe, File(runtimeBinDir, "CloudStream-Worker.exe"))
        copyExecutableIfChanged(File(javaHome, "bin/java.exe"), File(runtimeBinDir, "java.exe"))
    } else if (isLinuxHost) {
        if (!runtimeBinDir.exists()) runtimeBinDir.mkdirs()
        // Compose createRuntimeImage passes --strip-native-commands, removing bin/java needed by sandbox workers.
        copyExecutableIfChanged(File(javaHome, "bin/java"), File(runtimeBinDir, "java"), executable = true)
    }
}

tasks.matching { it.name.contains("RuntimeImage", ignoreCase = true) }.configureEach {
    doLast {
        outputs.files.forEach { file ->
            val binDir = if (file.name == "bin") file else File(file, "bin")
            if (binDir.exists() || File(file, "lib").exists()) {
                injectWorkerExecutables(binDir)
            }
        }
    }
}

fun syncPackagedMihonWorkerLibs(appResourcesDir: File) {
    val srcDir = mihonWorkerLibsDir.get().asFile
    if (!srcDir.exists()) return
    val targetDir = File(appResourcesDir, "mihon-worker-libs")
    if (!targetDir.exists()) targetDir.mkdirs()
    srcDir.copyRecursively(targetDir, overwrite = true)
}

data class WindowsJarNativeRule(
    val jarPattern: Regex,
    val nativeRootPrefix: String,
    val requiredEntry: String,
)

fun pruneNonWindowsNativesFromPackagedJars(distRoot: File) {
    if (!System.getProperty("os.name").lowercase().contains("win")) return

    val rules = listOf(
        WindowsJarNativeRule(
            jarPattern = Regex("""^sqlite-jdbc-\d.*\.jar$"""),
            nativeRootPrefix = "org/sqlite/native/",
            requiredEntry = "org/sqlite/native/Windows/x86_64/sqlitejdbc.dll",
        ),
        WindowsJarNativeRule(
            jarPattern = Regex("""^webp-imageio-\d.*\.jar$"""),
            nativeRootPrefix = "native/",
            requiredEntry = "native/Windows/x86_64/webp-imageio.dll",
        ),
        WindowsJarNativeRule(
            jarPattern = Regex("""^jna-\d.*\.jar$"""),
            nativeRootPrefix = "com/sun/jna/",
            requiredEntry = "com/sun/jna/win32-x86-64/jnidispatch.dll",
        ),
        WindowsJarNativeRule(
            jarPattern = Regex("""^zstd-kmp-jvm-\d.*\.jar$"""),
            nativeRootPrefix = "jni/",
            requiredEntry = "jni/amd64/zstd-kmp.dll",
        ),
        WindowsJarNativeRule(
            jarPattern = Regex("""^jansi-\d.*\.jar$"""),
            nativeRootPrefix = "org/fusesource/jansi/internal/native/",
            requiredEntry = "org/fusesource/jansi/internal/native/Windows/x86_64/jansi.dll",
        ),
    )

    val nativeExtensions = listOf(".so", ".dylib", ".jnilib", ".dll", ".a")
    val scanDirs = listOf(
        File(distRoot, "app"),
        File(distRoot, "app/resources/mihon-worker-libs"),
    ).filter { it.isDirectory }

    var totalBytesSaved = 0L
    for (dir in scanDirs) {
        val jars = dir.listFiles { f -> f.isFile && f.extension.equals("jar", ignoreCase = true) }.orEmpty()
        for (jarFile in jars) {
            val rule = rules.firstOrNull { it.jarPattern.matches(jarFile.name) } ?: continue
            var foundRequired = false
            val entriesToDrop = HashSet<String>()

            ZipFile(jarFile).use { zip ->
                val sigRegex = Regex("""^META-INF/.*\.(SF|RSA|DSA|EC)$""", RegexOption.IGNORE_CASE)
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (sigRegex.matches(entry.name)) {
                        throw GradleException("Refusing to strip signed JAR ${jarFile.name} (found ${entry.name})")
                    }
                    if (entry.name == rule.requiredEntry) {
                        foundRequired = true
                    } else if (entry.name.startsWith(rule.nativeRootPrefix) && !entry.isDirectory) {
                        // Restrict pruning to binary files so Java packages sharing the prefix (e.g. com/sun/jna/*.class) stay intact.
                        val lower = entry.name.lowercase()
                        if (nativeExtensions.any { lower.endsWith(it) }) {
                            entriesToDrop += entry.name
                        }
                    }
                }
            }

            if (!foundRequired) {
                throw GradleException("Expected Windows x64 native '${rule.requiredEntry}' missing from ${jarFile.absolutePath}")
            }
            if (entriesToDrop.isEmpty()) continue

            val beforeSize = jarFile.length()
            val tmpFile = File(jarFile.parentFile, "${jarFile.name}.pruning.tmp")
            ZipFile(jarFile).use { zip ->
                ZipOutputStream(tmpFile.outputStream().buffered()).use { zos ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val src = entries.nextElement()
                        if (src.name in entriesToDrop) continue
                        val dst = ZipEntry(src.name).apply {
                            time = src.time
                            comment = src.comment
                            extra = src.extra
                            method = src.method
                            if (src.method == ZipEntry.STORED) {
                                size = src.size
                                compressedSize = src.compressedSize
                                crc = src.crc
                            }
                        }
                        zos.putNextEntry(dst)
                        if (!src.isDirectory) {
                            zip.getInputStream(src).use { input -> input.copyTo(zos) }
                        }
                        zos.closeEntry()
                    }
                }
            }

            Files.move(tmpFile.toPath(), jarFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            val saved = beforeSize - jarFile.length()
            totalBytesSaved += saved
            logger.lifecycle(
                "Pruned ${entriesToDrop.size} non-Win/x64 natives from ${jarFile.name}: saved ${saved / 1024} KB",
            )
        }
    }
    if (totalBytesSaved > 0L) {
        logger.lifecycle("Total compressed JAR bytes removed by Windows native pruning: ${"%.2f".format(totalBytesSaved / (1024.0 * 1024.0))} MB")
    }
}

fun configureDistributablePostProcess(taskName: String, distSubdir: String) {
    tasks.matching { it.name == taskName }.configureEach {
        dependsOn(":mihon-worker:syncWorkerLibs")
        doLast {
            val distRoot = project.file("build/compose/binaries/$distSubdir/app/CloudStream-Desktop")
            val usesLinuxLayout = File(distRoot, "lib/app").isDirectory
            val runtimeBin = File(distRoot, if (usesLinuxLayout) "lib/runtime/bin" else "runtime/bin")
            injectWorkerExecutables(runtimeBin)
            val appResourcesDir = File(distRoot, if (usesLinuxLayout) "lib/app/resources" else "app/resources")
            syncPackagedMihonWorkerLibs(appResourcesDir)
            if (isLinuxHost) {
                val sandboxLauncher = File(appResourcesDir, "bin/cs3-sandbox-launcher")
                if (sandboxLauncher.isFile) {
                    sandboxLauncher.setExecutable(true, false)
                }
            }
            pruneNonWindowsNativesFromPackagedJars(distRoot)
        }
    }
}

configureDistributablePostProcess("createDistributable", "main")
configureDistributablePostProcess("createReleaseDistributable", "main-release")

fun configureVerifiedDebTask(taskName: String, distTaskName: String, distSubdir: String) {
    tasks.matching { it.name == taskName }.configureEach {
        dependsOn(distTaskName)
        actions.clear()
        doLast {
            val distDir = project.file("build/compose/binaries/$distSubdir/app/CloudStream-Desktop")
            val debDestDir = project.file("build/compose/binaries/$distSubdir/deb")
            if (debDestDir.exists()) {
                debDestDir.listFiles { f -> f.isFile && f.extension.equals("deb", ignoreCase = true) }?.forEach { it.delete() }
            } else {
                debDestDir.mkdirs()
            }
            val jpackageBin = File(org.gradle.internal.jvm.Jvm.current().javaHome, "bin/jpackage")
            val cmd = listOf(
                jpackageBin.absolutePath,
                "--type", "deb",
                "--app-image", distDir.absolutePath,
                "--dest", debDestDir.absolutePath,
                "--name", "CloudStream-Desktop",
                "--app-version", msiSemver,
                "--vendor", "CloudStream",
                "--copyright", "Copyright (C) CloudStream",
                "--description", "CloudStream Desktop Client",
                "--icon", project.file("src/main/resources/app_icon.png").absolutePath,
                "--linux-package-name", "cloudstream-desktop",
                "--linux-deb-maintainer", "cloudstream-desktop",
                "--linux-menu-group", "AudioVideo;Video",
            )
            val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val output = proc.inputStream.bufferedReader().readText()
            val code = proc.waitFor()
            val debFiles = debDestDir.listFiles { f -> f.isFile && f.extension.equals("deb", ignoreCase = true) }?.toList().orEmpty()
            if (code != 0 || debFiles.isEmpty()) {
                throw GradleException("jpackage --type deb failed ($code):\n$output")
            }
            val builtDeb = debFiles.first()
            val patchScript = rootProject.file("scripts/linux/patch-linux-deb.sh")
            val verifyScript = rootProject.file("scripts/linux/verify-linux-deb.sh")
            if (isLinuxHost && patchScript.isFile && verifyScript.isFile) {
                for (scriptFile in listOf(patchScript, verifyScript)) {
                    val scriptProc = ProcessBuilder("bash", scriptFile.absolutePath, builtDeb.absolutePath)
                        .directory(rootProject.projectDir)
                        .redirectErrorStream(true)
                        .start()
                    val scriptOut = scriptProc.inputStream.bufferedReader().readText()
                    val scriptCode = scriptProc.waitFor()
                    if (scriptCode != 0) {
                        throw GradleException("${scriptFile.name} failed ($scriptCode):\n$scriptOut")
                    }
                    logger.lifecycle(scriptOut.trim())
                }
            }
            logger.lifecycle("Packaged verified DEB from distributable image: ${builtDeb.absolutePath} (${builtDeb.length()} bytes)")
        }
    }
}

fun configureVerifiedMsiTask(taskName: String, distTaskName: String, distSubdir: String) {
    tasks.matching { it.name == taskName }.configureEach {
        dependsOn(distTaskName, ":unzipWix")
        actions.clear()
        doLast {
            val distDir = project.file("build/compose/binaries/$distSubdir/app/CloudStream-Desktop")
            val msiDestDir = project.file("build/compose/binaries/$distSubdir/msi")
            if (msiDestDir.exists()) {
                msiDestDir.listFiles { f -> f.isFile && f.extension.equals("msi", ignoreCase = true) }?.forEach { it.delete() }
            } else {
                msiDestDir.mkdirs()
            }
            val expectedMsi = File(msiDestDir, "CloudStream-Desktop-$msiSemver.msi")
            val jpackageExe = File(org.gradle.internal.jvm.Jvm.current().javaHome, "bin/jpackage.exe")
            val wixTaskOutputs = rootProject.tasks.findByPath(":unzipWix")?.outputs?.files?.files.orEmpty()
            val wixDirs = wixTaskOutputs.flatMap { outDir ->
                if (outDir.isDirectory) listOf(outDir, File(outDir, "bin")).filter { it.isDirectory } else emptyList()
            } + listOfNotNull(
                rootProject.layout.buildDirectory.dir("wix").get().asFile.takeIf { it.isDirectory },
                project.file("build/wix").takeIf { it.isDirectory },
            )

            val cmd = listOf(
                jpackageExe.absolutePath,
                "--type", "msi",
                "--app-image", distDir.absolutePath,
                "--dest", msiDestDir.absolutePath,
                "--name", "CloudStream-Desktop",
                "--app-version", msiSemver,
                "--vendor", "CloudStream",
                "--copyright", "Copyright (C) CloudStream",
                "--description", "CloudStream Desktop Client",
                "--license-file", project.file("../installer/LICENSE.rtf").absolutePath,
                "--icon", project.file("src/main/resources/app_icon.ico").absolutePath,
                "--win-menu",
                "--win-menu-group", "CloudStream Desktop",
                "--win-shortcut",
                "--win-upgrade-uuid", "d7e9b04f-723a-4467-84df-fcf470c1ae02",
            )
            val pb = ProcessBuilder(cmd).redirectErrorStream(true)
            if (wixDirs.isNotEmpty()) {
                val env = pb.environment()
                val curPath = env["PATH"] ?: env["Path"] ?: ""
                val newPath = wixDirs.joinToString(File.pathSeparator) { it.absolutePath } + File.pathSeparator + curPath
                env["PATH"] = newPath
                env["Path"] = newPath
            }
            val proc = pb.start()
            val output = proc.inputStream.bufferedReader().readText()
            val code = proc.waitFor()
            if (code != 0 || !expectedMsi.isFile) {
                throw GradleException("jpackage --type msi failed ($code):\n$output")
            }
            logger.lifecycle("Packaged verified MSI from distributable image: ${expectedMsi.absolutePath} (${expectedMsi.length()} bytes)")
        }
    }
}

if (isWindowsHost) {
    configureVerifiedMsiTask("packageMsi", "createDistributable", "main")
    configureVerifiedMsiTask("packageReleaseMsi", "createReleaseDistributable", "main-release")
} else if (isLinuxHost) {
    configureVerifiedDebTask("packageDeb", "createDistributable", "main")
    configureVerifiedDebTask("packageReleaseDeb", "createReleaseDistributable", "main-release")
}

fun configureDesktopTestEnvironment(testTask: Test) {
    testTask.dependsOn(":mihon-worker:syncWorkerLibs")
    if (isLinuxHost) {
        testTask.dependsOn(buildLinuxSandboxNatives)
        testTask.systemProperty(
            "cloudstream.linux.sandbox.dir",
            project.file("appResources/linux").absolutePath,
        )
    }
    val jniDir = project.file("appResources/$hostResourceOsDir/jni").absolutePath
    val mpvDir = project.file("appResources/$hostResourceOsDir/mpv").absolutePath
    val existingJavaLibPath = System.getProperty("java.library.path")?.takeIf { it.isNotBlank() }
    val combinedJavaLibPath = listOfNotNull(jniDir, existingJavaLibPath).joinToString(File.pathSeparator)
    testTask.systemProperty("mihon.worker.libs.dir", mihonWorkerLibsDir.get().asFile.absolutePath)
    testTask.systemProperty("java.library.path", combinedJavaLibPath)
    testTask.systemProperty("jna.library.path", listOf(mpvDir, jniDir).joinToString(File.pathSeparator))
    val requireMpvProp = project.findProperty("requireMpv")?.toString()
        ?: System.getProperty("cloudstream.requireMpv")
    requireMpvProp?.let { req ->
        testTask.systemProperty("cloudstream.requireMpv", req)
    }
    val requireNodeProp = project.findProperty("requireNode")?.toString()
        ?: System.getProperty("cloudstream.requireNode")
    requireNodeProp?.let { req ->
        testTask.systemProperty("cloudstream.requireNode", req)
    }
}

tasks.named<Test>("test") {
    configureDesktopTestEnvironment(this)
    val requestedTags = System.getProperty("tags")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
    useJUnitPlatform {
        if ("native" !in requestedTags) {
            excludeTags("native")
        }
    }
}

val nativeTest by tasks.registering(Test::class) {
    group = "verification"
    description = "Runs @Tag(\"native\") integration smoke tests against libmpv and JNI native bridges."
    val testSourceSet = sourceSets.named("test").get()
    testClassesDirs = testSourceSet.output.classesDirs
    classpath = testSourceSet.runtimeClasspath
    configureDesktopTestEnvironment(this)
    useJUnitPlatform {
        includeTags("native")
    }
}

fun registerDistributableSmokeTask(taskName: String, distTaskName: String, distSubdir: String) =
    tasks.register(taskName) {
        group = "verification"
        description = "Verifies packaged jpackage distributable ($distSubdir) layout and runs CloudStream-Desktop.exe --smoke-test."
        dependsOn(distTaskName)

        doLast {
            val distRoot = project.file("build/compose/binaries/$distSubdir/app/CloudStream-Desktop")
            val exeFile = if (isWindowsHost) {
                File(distRoot, "CloudStream-Desktop.exe")
            } else {
                File(distRoot, "bin/CloudStream-Desktop")
            }
            if (!exeFile.isFile) {
                throw GradleException("Packaged launcher missing at ${exeFile.absolutePath}")
            }
            val usesLinuxLayout = isLinuxHost || File(distRoot, "lib/app").isDirectory
            val requiredFiles = if (isWindowsHost) {
                listOf(
                    "runtime/bin/CloudStream-Worker.exe",
                    "runtime/bin/java.exe",
                    "app/resources/jni/player_bridge.dll",
                    "app/resources/jni/WebView2Loader.dll",
                )
            } else if (isLinuxHost) {
                listOf(
                    "bin/CloudStream-Desktop",
                    "lib/runtime/bin/java",
                    "lib/app/resources/bin/cs3-sandbox-launcher",
                    "lib/app/resources/jni/libcs3_linux_sandbox.so",
                    "lib/app/resources/jni/libplayer_bridge.so",
                )
            } else {
                listOf("runtime/bin/java")
            }
            for (rel in requiredFiles) {
                val f = File(distRoot, rel)
                if (!f.exists()) {
                    throw GradleException("Missing required packaged runtime file: ${f.absolutePath}")
                }
            }
            if (isLinuxHost) {
                for (execRel in listOf("bin/CloudStream-Desktop", "lib/runtime/bin/java", "lib/app/resources/bin/cs3-sandbox-launcher")) {
                    val execFile = File(distRoot, execRel)
                    if (!execFile.canExecute()) {
                        throw GradleException("Packaged Linux binary is not executable: ${execFile.absolutePath}")
                    }
                }
            }
            val workerLibsDir = File(
                distRoot,
                if (usesLinuxLayout) "lib/app/resources/mihon-worker-libs" else "app/resources/mihon-worker-libs",
            )
            val workerJars = workerLibsDir.listFiles { f -> f.isFile && f.extension.equals("jar", ignoreCase = true) }
            if (workerJars == null || workerJars.isEmpty()) {
                throw GradleException("Missing packaged mihon-worker-libs JARs under ${workerLibsDir.absolutePath}")
            }

            val requireMpv = project.findProperty("requireMpv")?.toString()?.equals("true", ignoreCase = true) == true
            if (isWindowsHost && requireMpv) {
                val mpvDll = File(distRoot, "app/resources/mpv/libmpv-2.dll")
                if (!mpvDll.isFile) {
                    throw GradleException("libmpv-2.dll missing from packaged distributable at ${mpvDll.absolutePath}")
                }
            }

            val smokeDataDir = project.layout.buildDirectory.dir("tmp/distributable-smoke-data-$distSubdir").get().asFile
            smokeDataDir.deleteRecursively()
            smokeDataDir.mkdirs()
            try {
                val cmd = mutableListOf(
                    exeFile.absolutePath,
                    "--smoke-test",
                    "--smoke-data-dir=${smokeDataDir.absolutePath}",
                    "--smoke-timeout-ms=35000",
                )
                if (requireMpv) {
                    cmd += "--require-mpv"
                }
                val proc = ProcessBuilder(cmd)
                    .directory(distRoot)
                    .redirectErrorStream(true)
                    .start()
                val output = proc.inputStream.bufferedReader().readText()
                val exited = proc.waitFor(45, TimeUnit.SECONDS)
                if (!exited) {
                    proc.destroyForcibly()
                    throw GradleException("Packaged smoke test timed out after 45s.\nOutput:\n$output")
                }
                if (proc.exitValue() != 0) {
                    throw GradleException("Packaged smoke test failed with exit code ${proc.exitValue()}.\nOutput:\n$output")
                }
                logger.lifecycle("$taskName passed:\n$output")
            } finally {
                smokeDataDir.deleteRecursively()
            }
        }
    }

val verifyDistributableSmoke = registerDistributableSmokeTask(
    taskName = "verifyDistributableSmoke",
    distTaskName = "createDistributable",
    distSubdir = "main",
)
val verifyReleaseDistributableSmoke = registerDistributableSmokeTask(
    taskName = "verifyReleaseDistributableSmoke",
    distTaskName = "createReleaseDistributable",
    distSubdir = "main-release",
)

fun writePortableMarker(task: org.gradle.api.tasks.bundling.AbstractArchiveTask, markerFile: Provider<RegularFile>) {
    task.doFirst {
        val f = markerFile.get().asFile
        f.parentFile.mkdirs()
        f.writeText(
            "# CloudStream Desktop Portable Configuration\n" +
                "# When this file is present, all user data, plugins, watch history, and caches\n" +
                "# are stored locally in 'CloudStreamData/' right next to the executable.\n",
        )
    }
}

fun registerPortableZipTask(taskName: String, distTaskName: String, distSubdir: String) =
    tasks.register(taskName, Zip::class) {
        group = "distribution"
        description = "Packages the standalone application ($distSubdir) into a portable zip archive with local data storage."
        dependsOn(distTaskName)

        val appDistDir = project.file("build/compose/binaries/$distSubdir/app/CloudStream-Desktop")
        val outputsDir = project.file("build/outputs")
        val appVer = resolvedAppVersion
        val markerFile = project.layout.buildDirectory.file("tmp/portable-win-$distSubdir.txt")

        destinationDirectory.set(outputsDir)
        archiveBaseName.set("CloudStream-Portable")
        archiveVersion.set(appVer)
        archiveClassifier.set("windows-x64")

        writePortableMarker(this, markerFile)

        from(appDistDir) {
            into("CloudStream-Portable")
        }

        from(markerFile) {
            rename { "portable.txt" }
            into("CloudStream-Portable")
        }
    }

fun registerPortableTarGzTask(taskName: String, distTaskName: String, distSubdir: String) =
    tasks.register(taskName, Tar::class) {
        group = "distribution"
        description = "Packages the standalone Linux application ($distSubdir) into a portable tar.gz archive with local data storage."
        dependsOn(distTaskName)

        val appDistDir = project.file("build/compose/binaries/$distSubdir/app/CloudStream-Desktop")
        val outputsDir = project.file("build/outputs")
        val appVer = resolvedAppVersion
        val markerFile = project.layout.buildDirectory.file("tmp/portable-linux-$distSubdir.txt")

        destinationDirectory.set(outputsDir)
        archiveBaseName.set("CloudStream-Portable")
        archiveVersion.set(appVer)
        archiveClassifier.set("linux-x64")
        archiveExtension.set("tar.gz")
        compression = Compression.GZIP

        writePortableMarker(this, markerFile)

        dirPermissions {
            unix("rwxr-xr-x")
        }

        // Gradle 9 normalizes Tar file entries to 0644 by default; preserve deterministic 0755/0644 from disk execute bits.
        val runningOnWindows = isWindowsHost
        from(appDistDir) {
            into("CloudStream-Portable")
            eachFile {
                permissions {
                    unix(if (!runningOnWindows && file.canExecute()) "rwxr-xr-x" else "rw-r--r--")
                }
            }
        }

        from(markerFile) {
            rename { "portable.txt" }
            into("CloudStream-Portable")
            filePermissions {
                unix("rw-r--r--")
            }
        }
    }

val packagePortableZip = registerPortableZipTask(
    taskName = "packagePortableZip",
    distTaskName = "createDistributable",
    distSubdir = "main",
)
val packageReleasePortableZip = registerPortableZipTask(
    taskName = "packageReleasePortableZip",
    distTaskName = "createReleaseDistributable",
    distSubdir = "main-release",
)
val packagePortableTarGz = registerPortableTarGzTask(
    taskName = "packagePortableTarGz",
    distTaskName = "createDistributable",
    distSubdir = "main",
)
val packageReleasePortableTarGz = registerPortableTarGzTask(
    taskName = "packageReleasePortableTarGz",
    distTaskName = "createReleaseDistributable",
    distSubdir = "main-release",
)

val verifyTrackedAssetsAndPrivacy by tasks.registering {
    group = "verification"
    description = "Verifies tracked runtime assets, processed badge resources, secret exclusion, and absence of gitignored required files."
    dependsOn(tasks.named("processResources"))
    val processedResourcesDirProvider = layout.buildDirectory.dir("resources/main")

    doLast {
        val repoRoot = rootProject.projectDir
        if (!File(repoRoot, ".git").exists()) {
            logger.lifecycle("Skipping verifyTrackedAssetsAndPrivacy: .git directory not present.")
            return@doLast
        }

        fun runGit(vararg args: String): String {
            val proc = ProcessBuilder(listOf("git", "-C", repoRoot.absolutePath) + args.toList())
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().readText()
            val code = proc.waitFor()
            if (code != 0) {
                throw GradleException("git ${args.joinToString(" ")} failed ($code):\n$out")
            }
            return out
        }

        val trackedFiles = runGit("ls-files", "-z")
            .split('\u0000')
            .filter { it.isNotBlank() }
            .toSet()

        val forbiddenTracked = trackedFiles.filter { path ->
            val norm = path.replace('\\', '/')
            val base = norm.substringAfterLast('/')
            base == "local.properties" ||
                base == ".env" ||
                base == "secrets.properties" ||
                norm.startsWith(".agents/") ||
                norm.startsWith(".gemini/") ||
                norm.startsWith("manifests/") ||
                norm.startsWith("plugins/") ||
                norm.startsWith("desktop-app/plugins/") ||
                base == "libmpv-2.dll" ||
                norm.endsWith(".db") ||
                norm.endsWith(".db-shm") ||
                norm.endsWith(".db-wal") ||
                norm.endsWith(".sqlite") ||
                norm.endsWith(".sqlite3") ||
                norm.endsWith(".cs3")
        }
        if (forbiddenTracked.isNotEmpty()) {
            throw GradleException("Forbidden local/secret/runtime files are tracked by Git:\n${forbiddenTracked.joinToString("\n")}")
        }

        val secretPattern = Regex("""(?:AIza[0-9A-Za-z\-_]{35}|ghp_[0-9A-Za-z]{36}|glpat-[0-9A-Za-z\-_]{20}|xoxb-[0-9A-Za-z\-]{10,})""")
        val scannableExt = setOf("kt", "kts", "properties", "json", "yml", "yaml", "js", "html", "md")
        val secretHits = mutableListOf<String>()
        for (rel in trackedFiles) {
            val ext = rel.substringAfterLast('.', "").lowercase()
            if (ext !in scannableExt) continue
            val f = File(repoRoot, rel)
            if (!f.isFile || f.length() > 1_000_000L) continue
            val content = f.readText()
            if (secretPattern.containsMatchIn(content)) {
                secretHits += rel
            }
        }
        if (secretHits.isNotEmpty()) {
            throw GradleException("Potential hardcoded secret tokens detected in tracked files:\n${secretHits.joinToString("\n")}")
        }

        val requiredResourcePrefixes = listOf(
            "desktop-app/src/main/resources/badges/rating_",
            "desktop-app/src/main/resources/badges/tracker_",
            "desktop-app/src/main/resources/badges/Badges-Black-White/",
            "desktop-app/src/main/resources/badges/LICENSE-",
            "desktop-app/src/main/resources/player-ui/",
            "desktop-app/src/main/resources/shaders/",
            "desktop-app/src/main/resources/fonts/",
            "desktop-app/appResources/windows/jni/",
        )
        val ignoredOutput = runGit("status", "--ignored", "-s", "desktop-app/src/main/resources", "desktop-app/appResources")
        val ignoredRequired = ignoredOutput.lines()
            .map { it.trimEnd() }
            .filter { it.startsWith("!! ") }
            .map { it.removePrefix("!! ").trim().trim('"').replace('\\', '/') }
            .filter { ignoredPath -> requiredResourcePrefixes.any { prefix -> ignoredPath.startsWith(prefix) } }

        if (ignoredRequired.isNotEmpty()) {
            throw GradleException(
                "Required runtime assets are gitignored and would be missing on remote CI:\n" +
                    ignoredRequired.joinToString("\n"),
            )
        }

        val badgeAssetRegex = Regex(""""((?:badges/)?(?:rating_|tracker_)[^"\r\n]+\.(?:png|svg))"""")
        val missingReferenced = mutableListOf<String>()
        for (rel in trackedFiles) {
            if (!rel.startsWith("desktop-app/src/main/kotlin/") || !rel.endsWith(".kt")) continue
            val f = File(repoRoot, rel)
            if (!f.isFile) continue
            val text = f.readText()
            badgeAssetRegex.findAll(text).forEach { match ->
                val raw = match.groupValues[1].removePrefix("badges/")
                val expectedTracked = "desktop-app/src/main/resources/badges/$raw"
                if (expectedTracked !in trackedFiles) {
                    missingReferenced += expectedTracked
                }
            }
        }
        if (missingReferenced.isNotEmpty()) {
            throw GradleException(
                "Code references badge assets that are not tracked in Git:\n" +
                    missingReferenced.distinct().joinToString("\n"),
            )
        }

        val processedResourcesDir = processedResourcesDirProvider.get().asFile
        val missingStyleTracked = referencedStyleBadges
            .map { "desktop-app/src/main/resources/badges/Badges-Black-White/$it" }
            .filter { it !in trackedFiles }
        if (missingStyleTracked.isNotEmpty()) {
            throw GradleException(
                "Code references style badge assets that are not tracked in Git:\n" +
                    missingStyleTracked.joinToString("\n"),
            )
        }
        val missingPackagedBadges = referencedStyleBadges
            .filter { name ->
                val processedFile = File(processedResourcesDir, "badges/Badges-Black-White/$name")
                !processedFile.isFile || processedFile.length() == 0L
            }
        if (missingPackagedBadges.isNotEmpty()) {
            throw GradleException(
                "Packaged resources are missing referenced style badges under build/resources/main/badges/Badges-Black-White/:\n" +
                    missingPackagedBadges.joinToString("\n"),
            )
        }

        logger.lifecycle("verifyTrackedAssetsAndPrivacy passed (${trackedFiles.size} tracked files verified, ${referencedStyleBadges.size} style badges packaged).")
    }
}

val verifyCiWorktreeParity by tasks.registering {
    group = "verification"
    description = "Runs the exact remote CI suite inside a clean detached git worktree matching actions/checkout."

    doLast {
        val repoRoot = rootProject.projectDir
        if (!File(repoRoot, ".git").exists()) {
            throw GradleException("verifyCiWorktreeParity requires a Git repository.")
        }

        val worktreeDir = rootProject.layout.buildDirectory.dir("tmp/ci-parity-worktree").get().asFile
        if (worktreeDir.exists()) {
            ProcessBuilder("git", "-C", repoRoot.absolutePath, "worktree", "remove", "--force", worktreeDir.absolutePath)
                .redirectErrorStream(true)
                .start()
                .waitFor()
            if (worktreeDir.exists()) {
                worktreeDir.deleteRecursively()
            }
        }
        worktreeDir.parentFile.mkdirs()

        fun runOrFail(dir: File, command: List<String>, streamOutput: Boolean = false) {
            val pb = ProcessBuilder(command)
                .directory(dir)
                .redirectErrorStream(true)
            val proc = pb.start()
            val captured = StringBuilder()
            proc.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    if (streamOutput) {
                        logger.lifecycle("[worktree-ci] $line")
                    } else {
                        captured.appendLine(line)
                    }
                }
            }
            val code = proc.waitFor()
            if (code != 0) {
                throw GradleException("Command failed ($code): ${command.joinToString(" ")}\n$captured")
            }
        }

        val uncommitted = ProcessBuilder("git", "-C", repoRoot.absolutePath, "status", "--porcelain")
            .redirectErrorStream(true)
            .start()
            .let { p -> p.inputStream.bufferedReader().readText().also { p.waitFor() } }
            .lines()
            .filter { it.isNotBlank() && !it.trim().endsWith("android-reference") }
        if (uncommitted.isNotEmpty()) {
            throw GradleException(
                "Refusing clean-worktree CI check while tracked files are uncommitted (commit or stage first so HEAD matches push):\n" +
                    uncommitted.joinToString("\n"),
            )
        }

        try {
            runOrFail(repoRoot, listOf("git", "worktree", "add", "--detach", worktreeDir.absolutePath, "HEAD"))
            val wtSubmoduleLib = File(worktreeDir, "android-reference/library")
            if (!wtSubmoduleLib.exists()) {
                val localSubmoduleCache = File(repoRoot, ".git/modules/android-reference")
                val submoduleCmd = if (localSubmoduleCache.exists()) {
                    listOf("git", "submodule", "update", "--init", "--recursive", "--reference", localSubmoduleCache.absolutePath)
                } else {
                    listOf("git", "submodule", "update", "--init", "--recursive")
                }
                runOrFail(worktreeDir, submoduleCmd, streamOutput = true)
            }

            val isWin = System.getProperty("os.name").lowercase().contains("win")
            val ciArgs = listOf(
                ":common:test",
                ":plugin-runtime:test",
                ":player-abstraction:test",
                ":mihon-ipc:test",
                ":mihon-compat:test",
                ":mihon-runtime:test",
                ":mihon-worker:test",
                ":desktop-app:test",
                ":desktop-app:nativeTest",
                ":desktop-app:assemble",
                ":desktop-app:verifyTrackedAssetsAndPrivacy",
                "jacocoTestReport",
                "--no-daemon",
                "--no-build-cache",
                "--console=plain",
            )
            val ciCmd = if (isWin) {
                listOf("cmd", "/c", File(worktreeDir, "gradlew.bat").absolutePath) + ciArgs
            } else {
                listOf(File(worktreeDir, "gradlew").absolutePath) + ciArgs
            }
            runOrFail(worktreeDir, ciCmd, streamOutput = true)
        } finally {
            ProcessBuilder("git", "-C", repoRoot.absolutePath, "worktree", "remove", "--force", worktreeDir.absolutePath)
                .redirectErrorStream(true)
                .start()
                .waitFor()
            if (worktreeDir.exists()) {
                worktreeDir.deleteRecursively()
            }
            ProcessBuilder("git", "-C", repoRoot.absolutePath, "worktree", "prune")
                .redirectErrorStream(true)
                .start()
                .waitFor()
        }
    }
}
