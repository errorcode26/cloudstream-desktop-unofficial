# Keep human-readable class/method names and line numbers for crash diagnostics
-dontobfuscate
-dontoptimize
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,Exceptions,SourceFile,LineNumberTable

# App and sandbox/mihon worker entry points
-keep public class com.lagradost.cloudstream3.desktop.MainKt {
    public static void main(java.lang.String[]);
}
-keep class com.lagradost.cloudstream3.desktop.sandbox.** { *; }
-keep class com.lagradost.mihon.** { *; }

# Pre-warmed via Class.forName in Main.kt
-keep class com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSession { *; }
-keep class com.lagradost.cloudstream3.desktop.ui.screens.settings.AppearanceConfig { *; }

# JNI native bridge and callbacks invoked from player_bridge.dll
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
-keep class com.lagradost.cloudstream3.desktop.player.webview.** { *; }

# JNA native interfaces and Struct field ordering
-keep class * implements com.sun.jna.Library { *; }
-keep class * extends com.sun.jna.Structure { *; }
-keep class com.sun.jna.** { *; }

# Runtime plugin API surface accessed dynamically by loaded extensions
-keep class com.lagradost.cloudstream3.* { *; }
-keep class com.lagradost.cloudstream3.actions.** { *; }
-keep class com.lagradost.cloudstream3.extractors.** { *; }
-keep class com.lagradost.cloudstream3.metaproviders.** { *; }
-keep class com.lagradost.cloudstream3.mvvm.** { *; }
-keep class com.lagradost.cloudstream3.network.** { *; }
-keep class com.lagradost.cloudstream3.plugins.** { *; }
-keep class com.lagradost.cloudstream3.services.** { *; }
-keep class com.lagradost.cloudstream3.syncproviders.** { *; }
-keep class com.lagradost.cloudstream3.utils.** { *; }
-keep class com.lagradost.nicehttp.** { *; }
-keep class com.lagradost.runtime.** { *; }
-keep class android.** { *; }
-keep class androidx.annotation.** { *; }
-keep class org.jsoup.** { *; }
-keep class org.json.** { *; }
-keep class com.google.gson.** { *; }
-keep class com.lagradost.mihon.ipc.** { *; }

# Kotlin reflection, kotlinx.serialization, Jackson, SQLite, Skiko, Crypto, Logging
-keep class kotlin.Metadata { *; }
-keep class kotlin.reflect.** { *; }
-keep class kotlinx.serialization.** { *; }
-keep,includedescriptorclasses class com.lagradost.**$$serializer { *; }
-keepclassmembers class com.lagradost.** {
    *** Companion;
}
-keepclassmembers class * {
    @kotlinx.serialization.Serializable <fields>;
    @kotlinx.serialization.SerialName <fields>;
}
-keep class com.fasterxml.jackson.** { *; }
-keep class org.bouncycastle.** { *; }
-keep class org.conscrypt.** { *; }
-keep class org.sqlite.** { *; }
-keep class app.cash.sqldelight.** { *; }
-keep class org.jetbrains.skiko.** { *; }
-keep class ch.qos.logback.** { *; }
-keep class org.slf4j.** { *; }

# ServiceLoader providers and dynamic UI frameworks (Decompose, Coil 3, Coroutines Swing, SQLite JDBC, ImageIO, Haze)
-keep class com.arkivanov.decompose.** { *; }
-keep class com.arkivanov.essenty.** { *; }
-keep class kotlinx.coroutines.swing.** { *; }
-keep class * implements kotlinx.coroutines.internal.MainDispatcherFactory { *; }
-keep class * implements kotlinx.coroutines.CoroutineExceptionHandler { *; }
-keep class coil3.util.** { *; }
-keep class * implements coil3.util.DecoderServiceLoaderTarget { *; }
-keep class * implements coil3.util.FetcherServiceLoaderTarget { *; }
-keep class org.sqlite.JDBC { *; }
-keep class * implements java.sql.Driver { *; }
-keep class * implements javax.imageio.spi.ImageReaderSpi { *; }
-keep class * implements javax.imageio.spi.ImageWriterSpi { *; }
-keep class dev.chrisbanes.haze.** { *; }

# Optional compile-only / platform-specific references in third-party dependencies
-dontwarn javax.**
-dontwarn sun.misc.**
-dontwarn org.codehaus.mojo.**
-dontwarn com.google.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.slf4j.**
-dontwarn ch.qos.logback.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.jetbrains.annotations.**
-dontwarn android.**
-dontwarn kotlin.**
-dontwarn kotlinx.**
-dontwarn io.coil_kt.**
-dontwarn io.netty.**
-dontwarn org.jboss.**
-dontwarn org.eclipse.**
-dontwarn reactor.blockhound.**
-dontwarn com.aayushatharva.**
-dontwarn org.apache.**
-dontwarn org.osgi.**
-dontwarn org.antlr.**
-dontwarn org.jsoup.**
-dontwarn dev.chrisbanes.haze.**
