package suwayomi.tachidesk.manga.impl.util

/*
 * Copyright (C) Contributors to the Suwayomi project
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

import io.github.oshai.kotlinlogging.KotlinLogging
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.FieldVisitor
import org.objectweb.asm.Handle
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

object BytecodeEditor {
    private val logger = KotlinLogging.logger {}
    const val TRANSFORM_VERSION = "2"
    private const val VERSION_ENTRY = "META-INF/mihoncompat.version"
    private const val TEMP_FILE_COMPAT = "xyz/nulldev/androidcompat/replace/java/io/TempFileCompat"

    /**
     * Replace some java class references inside a jar with new ones that behave like Androids
     *
     * @param jarFile The JarFile to replace class references in
     */
    @JvmOverloads
    fun fixAndroidClasses(
        jarFile: Path,
        compatStamp: String = TRANSFORM_VERSION,
    ) {
        transformJar(jarFile, jarFile, compatStamp)
    }

    fun stampForSource(sourceFile: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(sourceFile).buffered().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        return "$TRANSFORM_VERSION|$hex"
    }

    fun readCompatStamp(jarFile: Path): String? =
        runCatching {
            if (!Files.exists(jarFile) || Files.size(jarFile) == 0L) return null
            ZipFile(jarFile.toFile()).use { zip ->
                val entry = zip.getEntry(VERSION_ENTRY) ?: return null
                zip.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8).trim() }
            }
        }.getOrNull()

    fun isUpToDate(
        targetJar: Path,
        expectedStamp: String,
    ): Boolean = Files.exists(targetJar) && Files.size(targetJar) > 0L && readCompatStamp(targetJar) == expectedStamp

    fun ensureTransformedJar(
        sourceJar: Path,
        targetJar: Path,
    ): Path {
        val expectedStamp = stampForSource(sourceJar)
        if (isUpToDate(targetJar, expectedStamp)) {
            return targetJar
        }
        transformJar(sourceJar, targetJar, expectedStamp)
        return targetJar
    }

    private fun transformJar(
        sourceJar: Path,
        targetJar: Path,
        compatStamp: String,
    ) {
        targetJar.parent?.let { Files.createDirectories(it) }
        val tmpOut = targetJar.resolveSibling("${targetJar.fileName}.${System.nanoTime()}.tmp")
        try {
            // Stream via ZipFile + ZipOutputStream instead of ZipFileSystem because OpenJDK's
            // WindowsSecurity.checkAccessMask returns false for Files.isWritable inside AppContainer.
            ZipOutputStream(Files.newOutputStream(tmpOut).buffered()).use { zos ->
                val writtenEntries = HashSet<String>()
                ZipFile(sourceJar.toFile()).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        val entryName = entry.name.trimStart('/')
                        if (entryName.isEmpty() ||
                            entryName == VERSION_ENTRY ||
                            isSignatureEntry(entryName) ||
                            !writtenEntries.add(entryName)
                        ) {
                            continue
                        }
                        if (entry.isDirectory) {
                            zos.putNextEntry(ZipEntry(if (entryName.endsWith('/')) entryName else "$entryName/"))
                            zos.closeEntry()
                            continue
                        }
                        val rawBytes = zip.getInputStream(entry).use { it.readBytes() }
                        val outBytes = if (isValidClassBytes(entryName, rawBytes)) {
                            transformClassBytes(entryName, rawBytes)
                        } else {
                            rawBytes
                        }
                        zos.putNextEntry(ZipEntry(entryName))
                        zos.write(outBytes)
                        zos.closeEntry()
                    }
                }
                zos.putNextEntry(ZipEntry(VERSION_ENTRY))
                zos.write(compatStamp.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            Files.move(tmpOut, targetJar, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            runCatching { Files.deleteIfExists(tmpOut) }
        }
    }

    private fun isSignatureEntry(entryName: String): Boolean {
        val upper = entryName.uppercase()
        if (!upper.startsWith("META-INF/")) return false
        val rel = upper.removePrefix("META-INF/")
        if (rel.contains('/')) return false
        return rel.endsWith(".SF") || rel.endsWith(".RSA") || rel.endsWith(".DSA") || rel.endsWith(".EC")
    }

    private fun resolveStaticCompatCall(
        owner: String?,
        name: String?,
        desc: String?,
    ): Pair<String, String>? {
        if (owner == "java/io/File" && name == "createTempFile") {
            if (desc == "(Ljava/lang/String;Ljava/lang/String;)Ljava/io/File;" ||
                desc == "(Ljava/lang/String;Ljava/lang/String;Ljava/io/File;)Ljava/io/File;"
            ) {
                return TEMP_FILE_COMPAT to "createTempFile"
            }
        }
        if (owner == "kotlin/io/FilesKt" || owner == "kotlin/io/FilesKt__UtilsKt") {
            return when (name to desc) {
                "createTempFile" to "(Ljava/lang/String;Ljava/lang/String;Ljava/io/File;)Ljava/io/File;" ->
                    TEMP_FILE_COMPAT to "createTempFileKt"
                "createTempFile\$default" to "(Ljava/lang/String;Ljava/lang/String;Ljava/io/File;ILjava/lang/Object;)Ljava/io/File;" ->
                    TEMP_FILE_COMPAT to "createTempFileKtDefault"
                "createTempDir" to "(Ljava/lang/String;Ljava/lang/String;Ljava/io/File;)Ljava/io/File;" ->
                    TEMP_FILE_COMPAT to "createTempDirKt"
                "createTempDir\$default" to "(Ljava/lang/String;Ljava/lang/String;Ljava/io/File;ILjava/lang/Object;)Ljava/io/File;" ->
                    TEMP_FILE_COMPAT to "createTempDirKtDefault"
                else -> null
            }
        }
        return null
    }

    private fun isValidClassBytes(
        entryName: String,
        bytes: ByteArray,
    ): Boolean {
        if (!entryName.endsWith(".class") || bytes.size < 4) {
            return false
        }
        return (bytes[0].toInt() and 0xFF) == 0xCA &&
            (bytes[1].toInt() and 0xFF) == 0xFE &&
            (bytes[2].toInt() and 0xFF) == 0xBA &&
            (bytes[3].toInt() and 0xFF) == 0xBE
    }

    /**
     * The path where replacement classes will reside
     */
    private const val REPLACEMENT_PATH = "xyz/nulldev/androidcompat/replace"

    /**
     * List of classes that will be replaced
     */
    private val classesToReplace =
        listOf(
            "java/text/SimpleDateFormat",
        )

    /**
     * Replace direct references to the class, used on places
     * that don't have any other text then the class
     *
     * @return [String] of class or null if [String] was null
     */
    private fun String?.replaceDirectly() =
        when (this) {
            null -> null
            in classesToReplace -> "$REPLACEMENT_PATH/$this"
            else -> this
        }

    /**
     * Replace references to the class, used in places that have
     * other text around the class references
     *
     * @return [String] with class references replaced, or null if [String] was null
     */
    private fun String?.replaceIndirectly(): String? {
        if (this == null) return null
        var classReference: String = this
        classesToReplace.forEach {
            classReference = classReference.replace(it, "$REPLACEMENT_PATH/$it")
        }
        return classReference
    }

    private fun transformClassBytes(
        entryName: String,
        classBytes: ByteArray,
    ): ByteArray {
        logger.trace { "Transforming class entry: $entryName" }
        val cr = ClassReader(classBytes)
        val cw = ClassWriter(cr, 0)
        // Modify the class
        cr.accept(
            object : ClassVisitor(Opcodes.ASM9, cw) {
                // Modify field descriptor, for example
                // class MangaYes {
                //     val format = SimpleDateFormat("YYYY-MM-dd")
                // }
                override fun visitField(
                    access: Int,
                    name: String?,
                    desc: String?,
                    signature: String?,
                    cst: Any?,
                ): FieldVisitor? {
                    logger.trace { "CLass Field" to "${desc.replaceIndirectly()}: ${cst?.let { it::class.java.simpleName }}: $cst" }
                    return super.visitField(access, name, desc.replaceIndirectly(), signature, cst)
                }

                override fun visit(
                    version: Int,
                    access: Int,
                    name: String?,
                    signature: String?,
                    superName: String?,
                    interfaces: Array<out String>?,
                ) {
                    logger.trace { "Visiting $name: $signature: $superName" }
                    super.visit(version, access, name, signature, superName, interfaces)
                }

                // Modify method bytecode, for example
                // class MangaYes {
                //     fun fetchChapterList() {
                //         SimpleDateFormat("YYYY-MM-dd")
                //     }
                // }
                override fun visitMethod(
                    access: Int,
                    name: String,
                    desc: String,
                    signature: String?,
                    exceptions: Array<String?>?,
                ): MethodVisitor {
                    logger.trace { "Processing method $name: ${desc.replaceIndirectly()}: $signature" }
                    val mv: MethodVisitor? =
                        super.visitMethod(
                            access,
                            name,
                            desc.replaceIndirectly(),
                            signature,
                            exceptions,
                        )
                    return object : MethodVisitor(Opcodes.ASM9, mv) {
                        override fun visitLdcInsn(cst: Any?) {
                            logger.trace { "Ldc" to "${cst?.let { "${it::class.java.simpleName}: $it" }}" }
                            super.visitLdcInsn(cst)
                        }

                        // Replace method type, for example
                        // val format = DateFormat()
                        // fun fetchChapterList() {
                        //     if (format is SimpleDateFormat)
                        // }
                        override fun visitTypeInsn(
                            opcode: Int,
                            type: String?,
                        ) {
                            logger.trace {
                                "Type" to "$opcode: ${type.replaceDirectly()}"
                            }
                            super.visitTypeInsn(
                                opcode,
                                type.replaceDirectly(),
                            )
                        }

                        // Replace method field, for example
                        // fun fetchChapterList() {
                        //     val format = SimpleDateFormat("YYYY-MM-dd")
                        // }
                        override fun visitMethodInsn(
                            opcode: Int,
                            owner: String?,
                            name: String?,
                            desc: String?,
                            itf: Boolean,
                        ) {
                            if (opcode == Opcodes.INVOKESTATIC) {
                                val compatCall = resolveStaticCompatCall(owner, name, desc)
                                if (compatCall != null) {
                                    super.visitMethodInsn(
                                        opcode,
                                        compatCall.first,
                                        compatCall.second,
                                        desc,
                                        false,
                                    )
                                    return
                                }
                            }
                            logger.trace {
                                "Method" to "$opcode: ${owner.replaceDirectly()}: $name: ${desc.replaceIndirectly()}"
                            }
                            super.visitMethodInsn(
                                opcode,
                                owner.replaceDirectly(),
                                name,
                                desc.replaceIndirectly(),
                                itf,
                            )
                        }

                        // Replace class field call from method, for example
                        // val format = SimpleDateFormat("YYYY-MM-dd")
                        // fun fetchChapterList() {
                        //     format.format(Date())
                        // }
                        override fun visitFieldInsn(
                            opcode: Int,
                            owner: String?,
                            name: String?,
                            desc: String?,
                        ) {
                            logger.trace { "Field" to "$opcode: $owner: $name: ${desc.replaceIndirectly()}" }
                            super.visitFieldInsn(opcode, owner, name, desc.replaceIndirectly())
                        }

                        override fun visitInvokeDynamicInsn(
                            name: String?,
                            desc: String?,
                            bsm: Handle?,
                            vararg bsmArgs: Any?,
                        ) {
                            logger.trace { "InvokeDynamic" to "$name: $desc" }
                            super.visitInvokeDynamicInsn(name, desc, bsm, *bsmArgs)
                        }
                    }
                }
            },
            0,
        )
        return cw.toByteArray()
    }
}
