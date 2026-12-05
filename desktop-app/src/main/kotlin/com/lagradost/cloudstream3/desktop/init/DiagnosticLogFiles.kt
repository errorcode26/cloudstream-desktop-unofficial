package com.lagradost.cloudstream3.desktop.init

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

private const val MAX_EXCERPT_BYTES = 256 * 1024
internal const val APPLICATION_LOG_LINES = 250
private const val LOG_ARCHIVES = 3

internal fun readPreviousSessionLog(directory: File): List<String> {
    val previousFile = File(directory, "previous-session.log")
    if (!previousFile.isFile) return emptyList()
    val excerpt = previousFile.readDiagnosticTail()
    if (excerpt.isEmpty()) return emptyList()
    return excerpt.lineSequence().toList().takeLast(APPLICATION_LOG_LINES)
}

internal fun readApplicationLog(directory: File): List<String> {
    val filenames = listOf("app.log") + (1..LOG_ARCHIVES).map { "app.$it.log" }
    val lines = ArrayList<String>(APPLICATION_LOG_LINES)
    for (filename in filenames) {
        val excerpt = File(directory, filename).readDiagnosticTail()
        if (excerpt.isEmpty()) continue
        val recentLines = excerpt.lineSequence().toList().takeLast(APPLICATION_LOG_LINES - lines.size)
        lines.addAll(0, recentLines)
        if (lines.size == APPLICATION_LOG_LINES) break
    }
    return lines
}

internal fun File.readDiagnosticTail(): String = try {
    RandomAccessFile(this, "r").use { file ->
        val end = file.length()
        val start = (end - MAX_EXCERPT_BYTES).coerceAtLeast(0)
        val startsMidLine = if (start > 0) {
            file.seek(start - 1)
            file.read() != '\n'.code
        } else {
            false
        }
        val bytes = ByteArray((end - start).toInt())
        file.readFully(bytes)
        val text = bytes.decodeToString()
        val completeStart = if (startsMidLine) text.substringAfter('\n', "") else text
        completeStart.removeSuffix("\n").removeSuffix("\r")
    }
} catch (_: IOException) {
    ""
}

internal fun File.readDiagnosticHead(): String = try {
    inputStream().use { it.readNBytes(MAX_EXCERPT_BYTES).decodeToString() }
} catch (_: IOException) {
    ""
}
