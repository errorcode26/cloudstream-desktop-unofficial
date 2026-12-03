package com.lagradost.cloudstream3.desktop.sandbox.protocol

import com.sun.management.GarbageCollectorMXBean
import java.lang.management.BufferPoolMXBean
import java.lang.management.ManagementFactory
import java.lang.management.MemoryUsage

data class MemoryPoolSnapshot(val usedBytes: Long, val committedBytes: Long, val maxBytes: Long) {
    internal constructor(usage: MemoryUsage) : this(usage.used, usage.committed, usage.max)
}

data class GarbageCollectionSnapshot(
    val name: String,
    val count: Long,
    val totalMillis: Long,
    val lastEventMillis: Long?,
)

data class JvmMemorySnapshot(
    val uptimeMillis: Long,
    val heap: MemoryPoolSnapshot,
    val metaspace: MemoryPoolSnapshot?,
    val classSpace: MemoryPoolSnapshot?,
    val directBufferBytes: Long?,
    val loadedClasses: Int,
    val liveThreads: Int,
    val pluginCount: Int?,
    val garbageCollectors: List<GarbageCollectionSnapshot>,
) {
    companion object {
        fun capture(pluginCount: Int? = null): JvmMemorySnapshot {
            val pools = ManagementFactory.getMemoryPoolMXBeans()
            return JvmMemorySnapshot(
                uptimeMillis = ManagementFactory.getRuntimeMXBean().uptime,
                heap = MemoryPoolSnapshot(ManagementFactory.getMemoryMXBean().heapMemoryUsage),
                metaspace = pools.firstOrNull { it.name == "Metaspace" }?.usage?.let(::MemoryPoolSnapshot),
                classSpace = pools.firstOrNull { it.name == "Compressed Class Space" }?.usage?.let(::MemoryPoolSnapshot),
                directBufferBytes = ManagementFactory.getPlatformMXBeans(BufferPoolMXBean::class.java)
                    .firstOrNull { it.name == "direct" }?.memoryUsed?.takeIf { it >= 0 },
                loadedClasses = ManagementFactory.getClassLoadingMXBean().loadedClassCount,
                liveThreads = ManagementFactory.getThreadMXBean().threadCount,
                pluginCount = pluginCount,
                garbageCollectors = ManagementFactory.getGarbageCollectorMXBeans().map {
                    GarbageCollectionSnapshot(
                        name = it.name,
                        count = it.collectionCount,
                        totalMillis = it.collectionTime,
                        lastEventMillis = (it as? GarbageCollectorMXBean)?.lastGcInfo?.duration,
                    )
                },
            )
        }
    }
}
