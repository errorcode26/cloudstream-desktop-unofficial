package com.lagradost.runtime.security

/**
 * Capability-based security policy for CloudStream Desktop plugins.
 * Blocks dangerous OS/JVM/host capabilities while allowing benign JDK/ecosystem types automatically.
 */
object PluginSecurityPolicy {

    private val ALLOWED_CORE_PREFIXES = setOf(
        "kotlin.",
        "kotlinx.",
        "java.util.",
        "java.text.",
        "java.time.",
        "java.math.",
        "java.security.",
        "java.nio.charset.",
        "javax.crypto.",
        "javax.net.ssl.",
    )

    private val CLOUDSTREAM_ECOSYSTEM_PREFIXES = setOf(
        "com.lagradost.cloudstream3.",
        "com.lagradost.nicehttp.",
        "com.lagradost.api.",
        "com.lagradost.safefile.",
        "org.jsoup.",
        "com.fleeksoft.ksoup.",
        "com.fasterxml.jackson.",
        "com.google.gson.",
        "org.json.",
        "org.mozilla.",
        "com.evilsnow.rhino.",
        "org.schabi.newpipe.extractor.",
        "dev.whyoleg.cryptography.",
        "io.ktor.",
        "android.",
        "androidx.",
        "com.android.",
        "com.google.android.",
        "okhttp3.",
        "okio.",
    )

    private val HARD_DENY_EXACT = setOf(
        "java.lang.Process",
        "java.lang.ProcessBuilder",
        "java.lang.ProcessHandle",
        "java.lang.Compiler",
        "java.lang.SecurityManager",
        "java.lang.Thread",
        "java.lang.ThreadGroup",
        "java.lang.InheritableThreadLocal",
        "java.lang.ClassLoader",
        "java.lang.Module",
        "java.lang.ModuleLayer",
        "java.lang.StackWalker",
        "java.lang.RuntimePermission",
        "java.lang.reflect.ReflectPermission",
        "java.io.RandomAccessFile",
        "java.io.FileDescriptor",
        "java.io.Console",
        "java.awt.Desktop",
        "java.awt.Robot",
        "java.net.NetworkInterface",
        "java.net.Authenticator",
        "java.net.CookieHandler",
        "java.net.ProxySelector",
        "java.net.URLClassLoader",
        "java.net.URLStreamHandlerFactory",
    )

    private val HARD_DENY_PREFIXES = setOf(
        "java.lang.Process$",
        "java.lang.ProcessBuilder$",
        "java.lang.ProcessHandle$",
        "java.lang.Thread$",
        "java.lang.ThreadGroup$",
        "java.lang.ClassLoader$",
        "java.lang.Module$",
        "java.lang.ModuleLayer$",
        "java.lang.StackWalker$",
        "java.lang.instrument.",
        "java.lang.management.",
        "java.lang.module.",
        "java.lang.foreign.",
        "java.nio.file.",
        "java.nio.channels.",
        "java.io.ObjectInputStream",
        "java.io.ObjectInputFilter",
        "java.io.ObjectStreamClass",
        "java.net.http.",
        "java.net.spi.",
    )

    // Blocked across both untrusted and trusted plugins to protect host JVM & native bindings.
    private val HOST_INFRA_DENY_PREFIXES = setOf(
        "com.lagradost.common.",
        "com.lagradost.cloudstream3.desktop.",
        "com.lagradost.runtime.",
        "com.sun.jna.",
        "org.bytedeco.",
        "app.cash.sqldelight.",
    )

    private val UNSAFE_JDK_VENDOR_PREFIXES = setOf(
        "javax.script.",
        "javax.naming.",
        "javax.management.",
        "sun.",
        "jdk.",
        "com.sun.",
        "com.oracle.",
        "org.apache.",
        "org.w3c.",
        "org.xml.",
        "org.ietf.",
        "org.omg.",
    )

    private val DANGEROUS_UTIL_CLASSES = setOf(
        "java.util.concurrent.Executors",
        "java.util.concurrent.ForkJoinPool",
        "java.util.concurrent.ThreadPoolExecutor",
        "java.util.concurrent.ScheduledThreadPoolExecutor",
        "java.util.ServiceLoader",
        "java.util.jar.JarFile",
    )

    private val SAFE_INVOKE_CLASSES = setOf(
        "java.lang.invoke.LambdaMetafactory",
        "java.lang.invoke.MethodType",
        "java.lang.invoke.CallSite",
        "java.lang.invoke.ConstantCallSite",
        "java.lang.invoke.MutableCallSite",
        "java.lang.invoke.VolatileCallSite",
        "java.lang.invoke.StringConcatFactory",
        "java.lang.invoke.SerializedLambda",
        "java.lang.invoke.TypeDescriptor",
        "java.lang.invoke.TypeDescriptor\$OfField",
        "java.lang.invoke.TypeDescriptor\$OfMethod",
    )

    private val SAFE_LANG_SUBPACKAGES = setOf(
        "java.lang.annotation.",
        "java.lang.ref.",
        "java.lang.runtime.",
    )

    private val RAW_SOCKET_CLASSES = setOf(
        "java.net.Socket",
        "java.net.ServerSocket",
        "java.net.DatagramSocket",
        "java.net.MulticastSocket",
        "java.net.HttpURLConnection",
        "java.net.URLConnection",
        "javax.net.ssl.HttpsURLConnection",
    )

    private fun isExplicitlyDenied(className: String): Boolean =
        HARD_DENY_EXACT.contains(className) || HARD_DENY_PREFIXES.any { className.startsWith(it) }

    /**
     * Determines whether a class is permitted to be loaded or referenced by a plugin.
     * Enforces host-isolation and dangerous capability denies first, then permits safe runtime subsets.
     */
    fun isClassAllowed(className: String, hasSocketPermission: Boolean = false, isTrusted: Boolean = false): Boolean {
        if (isExplicitlyDenied(className)) {
            return false
        }

        if (className.startsWith("com.lagradost.runtime.loader.stubs.")) {
            return true
        }

        if (HOST_INFRA_DENY_PREFIXES.any { className.startsWith(it) } ||
            UNSAFE_JDK_VENDOR_PREFIXES.any { className.startsWith(it) }
        ) {
            return false
        }

        if (isTrusted) {
            return true
        }

        if (RAW_SOCKET_CLASSES.contains(className)) {
            return hasSocketPermission
        }

        if (className.startsWith("java.lang.invoke.")) {
            return SAFE_INVOKE_CLASSES.contains(className)
        }

        if (className.startsWith("java.lang.reflect.")) {
            return true
        }

        if (className.startsWith("java.lang.")) {
            // Allow benign top-level java.lang.* (StackTraceElement, exceptions, wrappers) and compiler
            // runtime helpers; sensitive subpackages/classes are filtered by HARD_DENY_* above.
            val remainder = className.removePrefix("java.lang.")
            return !remainder.contains('.') || SAFE_LANG_SUBPACKAGES.any { className.startsWith(it) }
        }

        if (className.startsWith("java.util.")) {
            if (DANGEROUS_UTIL_CLASSES.contains(className)) {
                return false
            }
        }

        if (className.startsWith("java.io.")) {
            // Standard File/stream constructors are jailed at runtime via PluginFileSecurityStub.
            return !className.removePrefix("java.io.").contains('.')
        }

        if (className.startsWith("java.nio.")) {
            val remainder = className.removePrefix("java.nio.")
            return className.startsWith("java.nio.charset.") || !remainder.contains('.')
        }

        if (className.startsWith("java.net.")) {
            // Only benign top-level URI/encoder/exception value types; raw sockets & java.net.http are filtered above.
            return !className.removePrefix("java.net.").contains('.')
        }

        return ALLOWED_CORE_PREFIXES.any { className.startsWith(it) } ||
            CLOUDSTREAM_ECOSYSTEM_PREFIXES.any { className.startsWith(it) }
    }

    /**
     * Helper for ASM bytecode scanners where internal JVM names use '/' instead of '.'.
     */
    fun isAsmOwnerAllowed(internalName: String, isTrusted: Boolean = false, hasSocketPermission: Boolean = false): Boolean {
        val cleanInternal = internalName.trimStart('[').removePrefix("L").removeSuffix(";")
        val dotName = cleanInternal.replace('/', '.')
        return isClassAllowed(dotName, hasSocketPermission = hasSocketPermission, isTrusted = isTrusted)
    }

    /**
     * Identifies whether a class belongs to the Java Platform, JDK internals, or host desktop application.
     */
    fun isSystemOrHostPackage(className: String): Boolean {
        return className.startsWith("java.") ||
            className.startsWith("javax.") ||
            UNSAFE_JDK_VENDOR_PREFIXES.any { className.startsWith(it) } ||
            HOST_INFRA_DENY_PREFIXES.any { className.startsWith(it) }
    }
}
