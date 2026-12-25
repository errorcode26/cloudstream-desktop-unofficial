package suwayomi.tachidesk.manga.impl.util

import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.os.Bundle
import com.googlecode.d2j.dex.Dex2jar
import com.googlecode.d2j.reader.MultiDexFileReader
import com.googlecode.dex2jar.tools.BaksmaliBaseDexExceptionHandler
import eu.kanade.tachiyomi.util.lang.Hash
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.dongliu.apk.parser.ApkFile
import net.dongliu.apk.parser.ApkParsers
import org.w3c.dom.Element
import org.w3c.dom.Node
import xyz.nulldev.androidcompat.pm.InstalledPackage.Companion.toList
import xyz.nulldev.androidcompat.pm.toPackageInfo
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import javax.xml.parsers.DocumentBuilderFactory

object PackageTools {
    private val logger = KotlinLogging.logger {}

    const val EXTENSION_FEATURE = "tachiyomi.extension"
    const val METADATA_SOURCE_CLASS = "tachiyomi.extension.class"
    const val METADATA_SOURCE_FACTORY = "tachiyomi.extension.factory"
    const val METADATA_NSFW = "tachiyomi.extension.nsfw"

    const val METADATA_NAME = "tachiyomix.name"
    const val METADATA_EXTENSION_LIB = "tachiyomix.extensionLib"
    const val METADATA_CONTENT_WARNING = "tachiyomix.contentWarning"

    const val LIB_VERSION_MIN = 1.3
    const val LIB_VERSION_MAX = 1.6

    fun dex2jar(
        dexOrApkFile: Path,
        jarFile: Path,
        errorDir: Path? = jarFile.parent,
    ) {
        val reader = MultiDexFileReader.open(Files.readAllBytes(dexOrApkFile))
        val handler = BaksmaliBaseDexExceptionHandler()
        Dex2jar
            .from(reader)
            .withExceptionHandler(handler)
            .reUseReg(false)
            .topoLogicalSort()
            .skipDebug(true)
            .optimizeSynchronized(false)
            .printIR(false)
            .noCode(false)
            .skipExceptions(false)
            .dontSanitizeNames(true)
            .computeFrames(true)
            .to(jarFile)
        if (handler.hasException()) {
            val errorFile = errorDir?.resolve("${dexOrApkFile.fileName}-dex2jar-error.txt")
            logger.error { "dex2jar reported errors converting ${dexOrApkFile.fileName}" }
            if (errorFile != null) {
                handler.dump(errorFile, emptyArray<String>())
            }
            throw IllegalStateException("dex2jar failed converting ${dexOrApkFile.fileName}")
        }
        BytecodeEditor.fixAndroidClasses(jarFile, BytecodeEditor.stampForSource(dexOrApkFile))
        copyApkAssetsToJar(dexOrApkFile, jarFile)
    }

    private fun copyApkAssetsToJar(
        apkFile: Path,
        jarFile: Path,
    ) {
        val assetEntries = linkedMapOf<String, ByteArray>()
        java.util.zip.ZipFile(apkFile.toFile()).use { apkZip ->
            val entries = apkZip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.name.startsWith("assets/") && !entry.isDirectory) {
                    assetEntries[entry.name] = apkZip.getInputStream(entry).use { it.readBytes() }
                }
            }
        }
        if (assetEntries.isEmpty()) return

        val tempJar = jarFile.resolveSibling("${jarFile.fileName}.tmp")
        java.util.zip.ZipInputStream(Files.newInputStream(jarFile).buffered()).use { zis ->
            java.util.zip.ZipOutputStream(Files.newOutputStream(tempJar).buffered()).use { zos ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.name.startsWith("META-INF/") && !assetEntries.containsKey(entry.name)) {
                        zos.putNextEntry(java.util.zip.ZipEntry(entry.name))
                        zis.copyTo(zos)
                        zos.closeEntry()
                    }
                    entry = zis.nextEntry
                }
                assetEntries.forEach { (name, bytes) ->
                    zos.putNextEntry(java.util.zip.ZipEntry(name))
                    zos.write(bytes)
                    zos.closeEntry()
                }
            }
        }
        Files.move(tempJar, jarFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    fun getJarManifest(jarFile: Path): AndroidManifestParser.AndroidManifest =
        java.util.zip.ZipFile(jarFile.toFile()).use { zip ->
            val manifestEntry = zip.getEntry("AndroidManifest.xml")
                ?: throw IllegalStateException("Missing AndroidManifest.xml in ${jarFile.fileName}")
            zip.getInputStream(manifestEntry).use { AndroidManifestParser.parse(it) }
        }

    fun getPackageInfo(apkFile: Path): PackageInfo =
        ApkParsers.getMetaInfo(apkFile.toFile()).toPackageInfo(apkFile.toFile()).apply {
            ApkFile(apkFile.toFile()).use { parsed ->
                val dbFactory = DocumentBuilderFactory.newInstance().apply {
                    setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                    setFeature("http://xml.org/sax/features/external-general-entities", false)
                    setFeature("http://xml.org/sax/features/external-parameter-entities", false)
                    setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
                    isXIncludeAware = false
                    isExpandEntityReferences = false
                }
                val dBuilder = dbFactory.newDocumentBuilder()
                val doc = parsed.manifestXml.byteInputStream().use { dBuilder.parse(it) }

                applicationInfo.metaData =
                    Bundle().apply {
                        val appTag = doc.getElementsByTagName("application").item(0)
                        appTag
                            ?.childNodes
                            ?.toList()
                            .orEmpty()
                            .asSequence()
                            .filter { it.nodeType == Node.ELEMENT_NODE }
                            .map { it as Element }
                            .filter { it.tagName == "meta-data" }
                            .forEach { element ->
                                val attrName = element.attributes.getNamedItem("android:name")?.nodeValue ?: return@forEach
                                val attrValue = element.attributes.getNamedItem("android:value")?.nodeValue
                                    ?: element.attributes.getNamedItem("android:resource")?.nodeValue
                                    ?: ""
                                putString(attrName, attrValue)
                            }
                    }

                signatures =
                    parsed.apkSingers
                        .flatMap { it.certificateMetas }
                        .map { Signature(it.data) }
                        .toTypedArray()
            }
        }

    fun getSignatureHash(pkgInfo: PackageInfo): String? {
        val signatures = pkgInfo.signatures
        return if (!signatures.isNullOrEmpty()) {
            Hash.sha256(signatures.first().toByteArray())
        } else {
            null
        }
    }

    private val lockByJar = ConcurrentHashMap<String, Mutex>()
    val jarLoaderMap = ConcurrentHashMap<String, URLClassLoader>()

    suspend fun loadExtensionSources(
        jar: Path,
        className: String,
    ): Any {
        val jarPath = jar.toAbsolutePath().toString()
        val mutex = lockByJar.computeIfAbsent(jarPath) { Mutex() }
        return mutex.withLock {
            val existingLoader = jarLoaderMap[jarPath]
            val classLoader = existingLoader ?: ChildFirstURLClassLoader(arrayOf<URL>(jar.toUri().toURL()))
            val classToLoad = Class.forName(className, false, classLoader)
            jarLoaderMap[jarPath] = classLoader
            classToLoad.getDeclaredConstructor().newInstance()
        }
    }

    fun unloadJar(jar: Path) {
        val jarPath = jar.toAbsolutePath().toString()
        val loader = jarLoaderMap.remove(jarPath)
        try {
            loader?.close()
        } catch (t: Throwable) {
            logger.warn(t) { "Failed closing classloader for $jarPath" }
        }
    }
}
