package com.lagradost.runtime.security

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PluginSecurityPolicyTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `benign JDK value, stack, stream, and compiler runtime classes are allowed without manual list`() {
        val allowed = listOf(
            "java.lang.StackTraceElement",
            "java.lang.MatchException",
            "java.lang.Record",
            "java.lang.ThreadLocal",
            "java.lang.runtime.ObjectMethods",
            "java.lang.runtime.SwitchBootstraps",
            "java.lang.invoke.SerializedLambda",
            "java.io.PrintWriter",
            "java.io.FilterInputStream",
            "java.nio.ByteBuffer",
            "java.nio.IntBuffer",
            "java.nio.charset.StandardCharsets",
            "java.net.URI",
            "java.net.HttpRetryException",
        )

        for (cls in allowed) {
            assertTrue(
                PluginSecurityPolicy.isClassAllowed(cls, hasSocketPermission = false, isTrusted = false),
                "Expected benign class $cls to be allowed",
            )
        }
    }

    @Test
    fun `dangerous capabilities stay denied across java lang io nio net invoke and host packages`() {
        val blocked = listOf(
            "java.lang.ProcessBuilder",
            "java.lang.ProcessHandle",
            "java.lang.ProcessHandle\$Info",
            "java.lang.Thread",
            "java.lang.Thread\$Builder",
            "java.lang.ClassLoader",
            "java.lang.SecurityManager",
            "java.lang.ModuleLayer",
            "java.lang.StackWalker",
            "java.lang.RuntimePermission",
            "java.lang.foreign.Linker",
            "java.lang.instrument.Instrumentation",
            "java.lang.management.ManagementFactory",
            "java.lang.module.ModuleFinder",
            "java.lang.invoke.MethodHandles",
            "java.lang.invoke.MethodHandles\$Lookup",
            "java.lang.invoke.VarHandle",
            "java.lang.reflect.ReflectPermission",
            "java.io.RandomAccessFile",
            "java.io.FileDescriptor",
            "java.io.ObjectInputStream",
            "java.nio.file.Files",
            "java.nio.file.Path",
            "java.nio.channels.SocketChannel",
            "java.nio.channels.FileChannel",
            "java.net.Socket",
            "java.net.NetworkInterface",
            "java.net.CookieHandler",
            "java.net.http.HttpClient",
            "java.util.concurrent.Executors",
            "java.util.jar.JarFile",
            "com.lagradost.common.storage.DesktopDataStore",
            "com.lagradost.cloudstream3.desktop.Main",
            "com.sun.jna.Native",
            "sun.misc.Unsafe",
        )

        for (cls in blocked) {
            assertFalse(
                PluginSecurityPolicy.isClassAllowed(cls, hasSocketPermission = false, isTrusted = false),
                "Expected dangerous class $cls to be denied",
            )
        }
    }

    @Test
    fun `StackTraceElement array and method calls pass PluginSecurityVerifier`() {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "com/example/plugin/SettingsCheck", null, "java/lang/Object", null)
        val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "openedFromSettings", "()Ljava/lang/String;", null, null)
        mv.visitCode()
        mv.visitTypeInsn(Opcodes.NEW, "java/lang/Throwable")
        mv.visitInsn(Opcodes.DUP)
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Throwable", "<init>", "()V", false)
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Throwable", "getStackTrace", "()[Ljava/lang/StackTraceElement;", false)
        mv.visitInsn(Opcodes.ICONST_0)
        mv.visitInsn(Opcodes.AALOAD)
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StackTraceElement", "getClassName", "()Ljava/lang/String;", false)
        mv.visitInsn(Opcodes.ARETURN)
        mv.visitMaxs(2, 0)
        mv.visitEnd()
        cw.visitEnd()

        val jar = File(tempDir, "StackCheck.jar")
        ZipOutputStream(jar.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("com/example/plugin/SettingsCheck.class"))
            zip.write(cw.toByteArray())
            zip.closeEntry()
        }

        PluginSecurityVerifier.verifyJar(jar, "stack-check", isTrusted = false)
    }
}
