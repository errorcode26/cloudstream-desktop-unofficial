package com.lagradost.cloudstream3.desktop.player

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerMetadataTransportTest {
    @Test
    fun `large source snapshots send one acknowledged frame at a time`() = runTest {
        val mapper = jacksonObjectMapper()
        val posted = mutableListOf<JsonNode>()
        val transport = PlayerMetadataTransport(
            parentScope = this,
            mapper = mapper,
            isCurrent = { true },
            post = { posted.add(mapper.readTree(it)) },
            dispatcher = StandardTestDispatcher(testScheduler),
        )
        try {
            transport.offer { snapshot(1_000, 120) }
            runCurrent()
            assertEquals(1, posted.size)
            transport.acknowledge(1, chunkIndex = 1)
            runCurrent()
            assertEquals(1, posted.size)

            val chunkCount = 24
            repeat(chunkCount) { chunk ->
                val packet = posted.last()
                assertEquals("metadata_source_chunk", packet.path("type").asText())
                assertEquals(chunk, packet.path("chunkIndex").asInt())
                assertTrue(packet.path("links").size() + packet.path("failedLinks").size() <= 48)
                transport.acknowledge(1, chunk)
                runCurrent()
                assertEquals(chunk + 2, posted.size)
            }
            val frames = posted.dropLast(1)
            assertEquals((0 until 1_000).toList(), frames.flatMap { it.path("links").map { row -> row.path("index").asInt() } })
            assertEquals((0 until 120).toList(), frames.flatMap { it.path("failedLinks").map { row -> row.path("index").asInt() } })
            val commit = posted.last()
            assertEquals("metadata_update", commit.path("type").asText())
            assertEquals(chunkCount, commit.path("sourceChunkCount").asInt())
            assertTrue(commit.path("value").path("links").isEmpty)
            assertTrue(commit.path("value").path("failedLinks").isEmpty)
            transport.acknowledge(1)
            runCurrent()
        } finally {
            transport.close()
        }
    }

    @Test
    fun `lost acknowledgement releases the next snapshot`() = runTest {
        val mapper = jacksonObjectMapper()
        val posted = mutableListOf<JsonNode>()
        val transport = PlayerMetadataTransport(
            parentScope = this,
            mapper = mapper,
            isCurrent = { true },
            post = { posted.add(mapper.readTree(it)) },
            dispatcher = StandardTestDispatcher(testScheduler),
            acknowledgementTimeoutMs = 100,
        )
        try {
            transport.offer { snapshot(100) }
            transport.offer { snapshot(3) }
            runCurrent()
            assertEquals(1, posted.size)

            advanceTimeBy(100)
            runCurrent()
            assertEquals(2, posted.size)
            val next = posted.last()
            assertEquals("metadata_update", next.path("type").asText())
            assertEquals(2L, next.path("sequence").asLong())
            assertEquals(3, next.path("value").path("links").size())
            transport.acknowledge(2)
            runCurrent()
        } finally {
            transport.close()
        }
    }

    private fun snapshot(sourceCount: Int, failureCount: Int = 0): MetadataUpdatePayloadWrapper {
        val links = List(sourceCount) { index ->
            LinkPayload(
                index = index,
                name = "Source $index",
                quality = 1080,
                isM3u8 = false,
                isDash = false,
                url = "https://example.invalid/$index",
            )
        }
        return MetadataUpdatePayloadWrapper(
            value = PlayerUiSyncState(
                plot = null,
                year = null,
                tags = null,
                isProbing = true,
                backdropUrl = null,
                logoUrl = null,
                currentLinkIndex = 0,
                failedLinks = links.take(failureCount).map { FailedLinkPayload(it.index, "Timeout", it.url) },
                links = links,
                episodes = emptyList(),
                audioTracks = emptyList(),
                subTracks = emptyList(),
                videoTracks = emptyList(),
                lazyAudioTracks = emptyList(),
                lazySubTracks = emptyList(),
                lazyVideoTracks = emptyList(),
                startPositionMs = 0,
                title = "Test video",
                shaders = emptyList(),
                activeShader = null,
                activeSubtitleFont = null,
                availableSubtitleFonts = emptyList(),
                activeSubtitleBackground = null,
                activeSubtitleBorderColor = null,
                activeSubtitleBorderSize = null,
                activeSubtitleShadowColor = null,
                activeSubtitleShadowOffset = null,
                activeSubtitleBlur = null,
                activeSubtitleBold = null,
                activeSubtitleItalic = null,
                activeLazyVideoTrackUrl = null,
                resolution = null,
                activeSubtitleOverrideEnabled = false,
            ),
        )
    }
}
