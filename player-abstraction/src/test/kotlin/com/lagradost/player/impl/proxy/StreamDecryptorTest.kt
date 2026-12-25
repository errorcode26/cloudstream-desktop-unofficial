package com.lagradost.player.impl.proxy

import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamDecryptorTest {

    private fun makeAtom(type: String, data: ByteArray): ByteArray {
        val size = data.size + 8
        val buffer = ByteBuffer.allocate(size)
        buffer.putInt(size)
        buffer.put(type.toByteArray(Charsets.ISO_8859_1))
        buffer.put(data)
        return buffer.array()
    }

    @Test
    fun testHexStringToByteArray() {
        val hex = "0123456789abcdef"
        val bytes = StreamDecryptor.hexStringToByteArray(hex)
        assertEquals(8, bytes.size)
        assertEquals(0x01.toByte(), bytes[0])
        assertEquals(0xef.toByte(), bytes[7])
    }

    @Test
    fun testExtractIvSizeFromInitWith16ByteIv() {
        // Construct tenc atom with 16-byte default IV size
        val tencData = ByteArray(24)
        tencData[0] = 0 // version 0
        tencData[6] = 1 // default_isProtected = 1
        tencData[7] = 16 // default_Per_Sample_IV_Size = 16

        val tencAtom = makeAtom("tenc", tencData)
        val schiAtom = makeAtom("schi", tencAtom)
        val sinfAtom = makeAtom("sinf", schiAtom)
        val moovAtom = makeAtom("moov", sinfAtom)

        val detectedIv = StreamDecryptor.extractIvSizeFromInit(moovAtom)
        assertEquals(16, detectedIv, "Should detect 16-byte IV size from tenc box")
    }

    @Test
    fun testExtractIvSizeFromInitWith8ByteIv() {
        // Construct tenc atom with 8-byte default IV size
        val tencData = ByteArray(24)
        tencData[0] = 0
        tencData[6] = 1
        tencData[7] = 8 // default_Per_Sample_IV_Size = 8

        val tencAtom = makeAtom("tenc", tencData)
        val schiAtom = makeAtom("schi", tencAtom)
        val sinfAtom = makeAtom("sinf", schiAtom)
        val moovAtom = makeAtom("moov", sinfAtom)

        val detectedIv = StreamDecryptor.extractIvSizeFromInit(moovAtom)
        assertEquals(8, detectedIv, "Should detect 8-byte IV size from tenc box")
    }

    @Test
    fun testExtractIvSizeDefaultsTo8WhenNoTenc() {
        val emptyMoov = makeAtom("moov", ByteArray(0))
        val detectedIv = StreamDecryptor.extractIvSizeFromInit(emptyMoov)
        assertEquals(8, detectedIv, "Should default to 8-byte IV when no tenc box is present")
    }

    @Test
    fun testCleanInitSegmentRemovesPssh() {
        val psshData = ByteArray(16)
        val psshAtom = makeAtom("pssh", psshData)
        val moovAtom = makeAtom("moov", ByteArray(0))

        val combined = psshAtom + moovAtom
        val cleaned = StreamDecryptor.cleanInitSegment(combined)

        // pssh should be completely stripped
        val cleanedString = String(cleaned, Charsets.ISO_8859_1)
        assertTrue(cleanedString.contains("moov"), "Cleaned init must preserve moov")
        assertTrue(!cleanedString.contains("pssh"), "Cleaned init must strip top-level pssh")
    }

    @Test
    fun testTruncatedSencAndTinySidxDoNotCrashOrFlipReferenceType() {
        val keyHex = "00112233445566778899aabbccddeeff"
        val kidHex = "ffeeddccbbaa99887766554433221100"

        // Truncated senc claims 2 samples but only provides 2 bytes of IV
        val truncatedSenc = ByteBuffer.allocate(10).apply {
            putInt(0) // version + flags
            putInt(2) // sample_count
            put(byteArrayOf(1, 2))
        }.array()
        val trun = ByteBuffer.allocate(16).apply {
            putInt(0x000201)
            putInt(1)
            putInt(24)
            putInt(4)
        }.array()
        val moof = makeAtom("moof", makeAtom("mfhd", ByteArray(8)) + makeAtom("traf", makeAtom("trun", trun) + makeAtom("senc", truncatedSenc)))
        val pssh = makeAtom("pssh", ByteArray(32))
        // sidx v0 with 1 ref whose size (10) is smaller than totalOverhead (pssh + senc)
        val sidxData = ByteBuffer.allocate(36).apply {
            putInt(0) // version=0, flags=0
            putInt(1) // ref_id
            putInt(1) // timescale
            putInt(0) // earliest_presentation_time
            putInt(0) // first_offset
            putShort(0) // reserved
            putShort(1) // ref_count = 1
            putInt(10) // reference_type=0, referenced_size=10
            putInt(1) // subsegment_duration
            putInt(0) // starts_with_sap / sap
        }.array()
        val sidx = makeAtom("sidx", sidxData)
        val segment = pssh + sidx + moof + makeAtom("mdat", ByteArray(4))

        val out = StreamDecryptor.decryptMediaSegment(segment, kidHex, keyHex)
        val outBuf = ByteBuffer.wrap(out)
        val outSidxSize = outBuf.getInt(0)
        assertEquals("sidx", String(out, 4, 4, Charsets.ISO_8859_1))
        assertTrue(outSidxSize >= 24 + 12)
        // reference_type bit (bit 31) must remain 0 and size must remain 10 (not negative/corrupted)
        assertEquals(10, outBuf.getInt(8 + 24))
    }

    @Test
    fun testMultiMoofResetsPerMoofOverhead() {
        val keyHex = "00112233445566778899aabbccddeeff"
        val kidHex = "ffeeddccbbaa99887766554433221100"

        fun makeMoofAndMdat(trunOffset: Int, sencBytes: Int): Pair<ByteArray, Int> {
            val senc = ByteBuffer.allocate(8 + sencBytes).apply {
                putInt(0)
                putInt(0) // 0 samples so we inspect trun offset directly
            }.array()
            val sencBox = makeAtom("senc", senc)
            val trun = ByteBuffer.allocate(12).apply {
                putInt(0x000001) // data_offset present
                putInt(0) // sample_count
                putInt(trunOffset)
            }.array()
            val moof = makeAtom("moof", makeAtom("mfhd", ByteArray(8)) + makeAtom("traf", makeAtom("trun", trun) + sencBox))
            return (moof + makeAtom("mdat", ByteArray(4))) to sencBox.size
        }

        val (frag1, overhead1) = makeMoofAndMdat(100, 16)
        val (frag2, overhead2) = makeMoofAndMdat(200, 8)
        val out = StreamDecryptor.decryptMediaSegment(frag1 + frag2, kidHex, keyHex)

        // Extract trun data_offset from both moof boxes in output
        val offsets = mutableListOf<Int>()
        var pos = 0
        val buf = ByteBuffer.wrap(out)
        while (pos + 8 <= out.size) {
            val sz = buf.getInt(pos)
            val type = String(out, pos + 4, 4, Charsets.ISO_8859_1)
            if (type == "moof") {
                var p2 = pos + 8
                while (p2 + 8 <= pos + sz) {
                    val sz2 = buf.getInt(p2)
                    val t2 = String(out, p2 + 4, 4, Charsets.ISO_8859_1)
                    if (t2 == "traf") {
                        var p3 = p2 + 8
                        while (p3 + 8 <= p2 + sz2) {
                            val sz3 = buf.getInt(p3)
                            val t3 = String(out, p3 + 4, 4, Charsets.ISO_8859_1)
                            if (t3 == "trun") offsets.add(buf.getInt(p3 + 8 + 8))
                            p3 += sz3
                        }
                    }
                    p2 += sz2
                }
            }
            pos += sz
        }
        assertEquals(listOf(100 - overhead1, 200 - overhead2), offsets)
    }
}
