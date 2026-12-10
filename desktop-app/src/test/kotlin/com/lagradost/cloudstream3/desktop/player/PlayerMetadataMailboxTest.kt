package com.lagradost.cloudstream3.desktop.player

import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class PlayerMetadataMailboxTest {
    @Test
    fun replacedRequestsDoNotBuildMetadata() {
        val built = mutableListOf<Int>()
        val mailbox = PlayerMetadataMailbox<() -> Unit> { _, build -> build() }
        (1..1_000).forEach { count ->
            mailbox.offer { built.add(count) }
        }

        assertEquals(listOf(1), built)
        mailbox.acknowledge(1)
        assertEquals(listOf(1, 1_000), built)
    }

    @Test
    fun slowWebViewReceivesOnlyTheLatestWaitingSnapshot() {
        val sent = mutableListOf<Pair<Long, Int>>()
        val mailbox = PlayerMetadataMailbox<Int> { sequence, sourceCount ->
            sent.add(sequence to sourceCount)
        }

        (1..1_000).forEach(mailbox::offer)
        assertEquals(listOf(1L to 1), sent)
        mailbox.acknowledge(0)
        assertEquals(listOf(1L to 1), sent)
        mailbox.acknowledge(1)
        assertEquals(listOf(1L to 1, 2L to 1_000), sent)

        mailbox.offer(1_001)
        mailbox.close()
        mailbox.acknowledge(2)
        mailbox.offer(1_002)
        assertEquals(listOf(1L to 1, 2L to 1_000), sent)
    }
}
