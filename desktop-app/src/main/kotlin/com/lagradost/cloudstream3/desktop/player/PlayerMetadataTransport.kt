package com.lagradost.cloudstream3.desktop.player

import com.fasterxml.jackson.databind.ObjectMapper
import com.lagradost.common.logging.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal class PlayerMetadataTransport(
    parentScope: CoroutineScope,
    private val mapper: ObjectMapper,
    private val isCurrent: () -> Boolean,
    private val post: (String) -> Unit,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val acknowledgementTimeoutMs: Long = 5_000,
) {
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]) + dispatcher)
    private val awaiting = AtomicReference<Receipt?>()
    private val rendererGeneration = AtomicLong()
    private var appliedSources: AppliedSources? = null
    private val mailbox = PlayerMetadataMailbox<() -> MetadataUpdatePayloadWrapper> { sequence, build ->
        val completeSnapshot = this::acknowledge
        scope.launch {
            var delivered = false
            try {
                if (!isCurrent()) return@launch
                val generation = rendererGeneration.get()
                val snapshot = build()
                val state = snapshot.value
                val previous = appliedSources?.takeIf { it.generation == generation }
                val reuseLinks = previous?.links == state.links
                val reuseFailedLinks = previous?.failedLinks == state.failedLinks
                val outgoing = snapshot.copy(
                    value = state.copy(
                        links = if (reuseLinks) emptyList() else state.links,
                        failedLinks = if (reuseFailedLinks) emptyList() else state.failedLinks,
                    ),
                    reuseLinks = reuseLinks,
                    reuseFailedLinks = reuseFailedLinks,
                )
                for (frame in metadataFrames(sequence, outgoing)) {
                    if (!isCurrent()) return@launch
                    if (!sendFrame(generation, sequence, frame)) {
                        if (generation == rendererGeneration.get()) {
                            val part = frame.chunkIndex?.let { "source chunk $it" } ?: "commit"
                            AppLogger.w("Player:Web", "Metadata snapshot $sequence $part was not acknowledged")
                        }
                        return@launch
                    }
                }
                if (generation == rendererGeneration.get()) {
                    appliedSources = AppliedSources(generation, state.links, state.failedLinks)
                    delivered = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.e("Player:Web", "Could not send metadata snapshot", e)
            } finally {
                // A missed commit acknowledgement leaves the renderer's retained rows unknown.
                if (!delivered) appliedSources = null
                completeSnapshot(sequence)
            }
        }
    }

    fun offer(build: () -> MetadataUpdatePayloadWrapper) = mailbox.offer(build)

    fun acknowledge(sequence: Long, chunkIndex: Int? = null) {
        val receipt = awaiting.get() ?: return
        if (receipt.sequence == sequence && receipt.chunkIndex == chunkIndex && receipt.generation == rendererGeneration.get()) {
            receipt.applied.complete(true)
        }
    }

    fun rendererReady() {
        val generation = rendererGeneration.incrementAndGet()
        awaiting.get()?.takeIf { it.generation < generation }?.applied?.complete(false)
    }

    fun close() {
        mailbox.close()
        scope.cancel()
    }

    private suspend fun sendFrame(generation: Long, sequence: Long, frame: MetadataFrame): Boolean {
        val json = mapper.writeValueAsString(frame.payload)
        currentCoroutineContext().ensureActive()
        val receipt = Receipt(generation, sequence, frame.chunkIndex)
        awaiting.set(receipt)
        try {
            if (generation != rendererGeneration.get()) return false
            post(json)
            return withTimeoutOrNull(acknowledgementTimeoutMs) { receipt.applied.await() } == true
        } finally {
            awaiting.compareAndSet(receipt, null)
        }
    }

    private class Receipt(val generation: Long, val sequence: Long, val chunkIndex: Int?) {
        val applied = CompletableDeferred<Boolean>()
    }

    private data class AppliedSources(
        val generation: Long,
        val links: List<LinkPayload>,
        val failedLinks: List<FailedLinkPayload>,
    )
}

private const val SOURCE_ROWS_PER_FRAME = 48

private data class MetadataFrame(val payload: Any, val chunkIndex: Int? = null)

private data class MetadataSourceChunk(
    val type: String = "metadata_source_chunk",
    val sequence: Long,
    val chunkIndex: Int,
    val links: List<LinkPayload> = emptyList(),
    val failedLinks: List<FailedLinkPayload> = emptyList(),
)

private fun metadataFrames(sequenceId: Long, snapshot: MetadataUpdatePayloadWrapper): Sequence<MetadataFrame> = sequence {
    val state = snapshot.value
    if (state.links.size + state.failedLinks.size <= SOURCE_ROWS_PER_FRAME) {
        yield(MetadataFrame(snapshot.copy(sequence = sequenceId)))
        return@sequence
    }

    var chunkIndex = 0
    for (links in state.links.asSequence().chunked(SOURCE_ROWS_PER_FRAME)) {
        yield(MetadataFrame(MetadataSourceChunk(sequence = sequenceId, chunkIndex = chunkIndex, links = links), chunkIndex))
        chunkIndex++
    }
    for (failures in state.failedLinks.asSequence().chunked(SOURCE_ROWS_PER_FRAME)) {
        yield(MetadataFrame(MetadataSourceChunk(sequence = sequenceId, chunkIndex = chunkIndex, failedLinks = failures), chunkIndex))
        chunkIndex++
    }
    yield(
        MetadataFrame(
            snapshot.copy(
                sequence = sequenceId,
                value = state.copy(links = emptyList(), failedLinks = emptyList()),
                sourceChunkCount = chunkIndex,
            ),
        ),
    )
}
