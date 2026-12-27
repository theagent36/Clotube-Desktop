package com.clotube.desktop.media

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VideoPlaybackStatsTest {

    @Test
    fun matroskaHdr10PqAndBt2020Detected() {
        val colour = ebmlElement(
            0x55B0L,
            ebmlElement(0x55B1L, byteArrayOf(9)) + // Matrix BT.2020 NCL
                ebmlElement(0x55BAL, byteArrayOf(16)) + // Transfer PQ (ST 2084)
                ebmlElement(0x55BBL, byteArrayOf(9)) // Primaries BT.2020
        )
        val mkv = buildSyntheticMkv(
            codecId = "V_MPEGH/ISO/HEVC",
            videoChildren = colour,
            hevcBitDepth = 10
        )
        assertTrue(ContainerHdrProbe.isMatroska(mkv))
        val parsed = ContainerHdrProbe.parseMatroskaBytes(mkv)
        assertEquals(HdrDetectionState.HDR, parsed.hdrInfo.state)
        assertEquals("HDR10", parsed.hdrInfo.format)
        assertEquals("PQ", parsed.hdrInfo.transfer)
        assertEquals("BT.2020", parsed.hdrInfo.primaries)
        assertEquals(10, parsed.bitDepth)
    }

    @Test
    fun matroskaDolbyVisionWithPqDetected() {
        val colour = ebmlElement(
            0x55B0L,
            ebmlElement(0x55BAL, byteArrayOf(16)) +
                ebmlElement(0x55BBL, byteArrayOf(9))
        )
        // BlockAddIDType = 'dvvC' (0x64767643)
        val dvMapping = ebmlElement(
            0x41E4L,
            ebmlElement(0x41E7L, byteArrayOf(0x64, 0x76, 0x76, 0x43))
        )
        val mkv = buildSyntheticMkv(
            codecId = "V_MPEGH/ISO/HEVC",
            videoChildren = colour,
            trackChildren = dvMapping,
            hevcBitDepth = 10
        )
        val parsed = ContainerHdrProbe.parseMatroskaBytes(mkv)
        assertEquals(HdrDetectionState.HDR, parsed.hdrInfo.state)
        assertEquals("Dolby Vision / HDR10", parsed.hdrInfo.format)
        assertEquals(10, parsed.bitDepth)
    }

    @Test
    fun matroskaSdrBt709Detected() {
        val colour = ebmlElement(
            0x55B0L,
            ebmlElement(0x55BAL, byteArrayOf(1)) + // BT.709
                ebmlElement(0x55BBL, byteArrayOf(1)) // BT.709
        )
        val mkv = buildSyntheticMkv(
            codecId = "V_MPEG4/ISO/AVC",
            videoChildren = colour
        )
        val parsed = ContainerHdrProbe.parseMatroskaBytes(mkv)
        assertEquals(HdrDetectionState.SDR, parsed.hdrInfo.state)
        assertEquals("BT.709", parsed.hdrInfo.primaries)
        assertEquals("BT.709", parsed.hdrInfo.transfer)
    }

    @Test
    fun matroskaSeekHeadTracksOffsetResolved() {
        val ebmlHeader = ebmlElement(0x1A45DFA3L, byteArrayOf(0x42, 0x86.toByte(), 0x81.toByte(), 0x01))
        val seekEntry = ebmlElement(
            0x4DBBL,
            ebmlElement(0x53ABL, byteArrayOf(0x16, 0x54, 0xAE.toByte(), 0x6B)) +
                ebmlElement(0x53ACL, byteArrayOf(0x00, 0x10, 0x00)) // 4096 bytes after Segment data start
        )
        val seekHead = ebmlElement(0x114D9B74L, seekEntry)
        val seg = ebmlElement(0x18538067L, seekHead)
        val full = ebmlHeader + seg
        val segDataStart = ebmlHeader.size + 4 + 1 // Segment ID (4 bytes) + 1-byte size vint
        assertEquals(segDataStart.toLong() + 4096L, ContainerHdrProbe.findMatroskaTracksFileOffset(full))
    }

    @Test
    fun mp4NclxHlgAndBitDepthDetected() {
        val ftyp = mp4Box("ftyp", "isom".toByteArray(Charsets.US_ASCII) + ByteArray(4))
        val colr = mp4Box(
            "colr",
            "nclx".toByteArray(Charsets.US_ASCII) +
                byteArrayOf(0, 9, 0, 18, 0, 9, 0) // BT.2020, HLG (18), BT.2020 NCL
        )
        val hvcC = ByteArray(23).apply {
            this[17] = 2 // bitDepthLumaMinus8 = 2 -> 10-bit
        }
        val sampleEntryHeader = ByteArray(78)
        val hvc1 = mp4Box("hvc1", sampleEntryHeader + colr + mp4Box("hvcC", hvcC))
        val stsd = mp4Box("stsd", ByteArray(4) + byteArrayOf(0, 0, 0, 1) + hvc1)
        val moov = mp4Box("moov", mp4Box("trak", mp4Box("mdia", mp4Box("minf", mp4Box("stbl", stsd)))))
        val mp4 = ftyp + moov

        assertTrue(ContainerHdrProbe.looksLikeMp4(mp4))
        val parsed = ContainerHdrProbe.parseMp4Bytes(mp4)
        assertEquals(HdrDetectionState.HDR, parsed.hdrInfo.state)
        assertEquals("HLG", parsed.hdrInfo.format)
        assertEquals("BT.2020", parsed.hdrInfo.primaries)
        assertEquals(10, parsed.bitDepth)
    }

    @Test
    fun mp4DolbyVisionBoxDetected() {
        val ftyp = mp4Box("ftyp", "mp42".toByteArray(Charsets.US_ASCII) + ByteArray(4))
        val dvhe = mp4Box("dvhe", ByteArray(78) + mp4Box("dvvC", ByteArray(24)))
        val stsd = mp4Box("stsd", ByteArray(8) + dvhe)
        val moov = mp4Box("moov", mp4Box("trak", mp4Box("mdia", mp4Box("minf", mp4Box("stbl", stsd)))))
        val parsed = ContainerHdrProbe.parseMp4Bytes(ftyp + moov)
        assertEquals(HdrDetectionState.HDR, parsed.hdrInfo.state)
        assertEquals("Dolby Vision", parsed.hdrInfo.format)
    }

    @Test
    fun connectionSpeedTrackerCalculatesRollingThroughputAndIdleState() {
        val id = "test_stream_speed_id"
        ConnectionSpeedTracker.clear(id)
        val t0 = 10_000L
        ConnectionSpeedTracker.recordBytes(id, 1_000_000, t0)
        ConnectionSpeedTracker.recordBytes(id, 1_000_000, t0 + 250L)
        ConnectionSpeedTracker.recordBytes(id, 1_000_000, t0 + 500L)
        ConnectionSpeedTracker.recordBytes(id, 1_000_000, t0 + 750L)

        val active = ConnectionSpeedTracker.snapshot(id, t0 + 750L)
        assertTrue(active.isActivelyTransferring)
        assertTrue(active.currentBytesPerSec > 3_500_000.0 && active.currentBytesPerSec < 4_500_000.0)
        assertTrue(VideoStatsFormatter.formatConnectionSpeed(active, 0.0).contains("Mbps"))

        val idle = ConnectionSpeedTracker.snapshot(id, t0 + 5_000L)
        assertFalse(idle.isActivelyTransferring)
        assertEquals(0.0, idle.currentBytesPerSec)
        assertTrue(idle.lastActiveBytesPerSec > 3_500_000.0)
        assertTrue(VideoStatsFormatter.formatConnectionSpeed(idle, 0.0).startsWith("Buffered (last "))
        ConnectionSpeedTracker.clear(id)
    }

    @Test
    fun extractStreamFileIdMatchesOnlyLocalLoopback() {
        assertEquals(
            "abc_123",
            ConnectionSpeedTracker.extractStreamFileId("http://127.0.0.1:54321/stream?id=abc_123&token=xyz")
        )
        assertNull(
            ConnectionSpeedTracker.extractStreamFileId("http://192.168.1.25:45678/stream?id=abc_123")
        )
    }

    @Test
    fun formattersProduceExpectedLabels() {
        assertEquals("HEVC (H.265) • 10-bit", VideoStatsFormatter.formatCodec("hevc", bitDepth = 10))
        assertEquals("H.264 (AVC)", VideoStatsFormatter.formatCodec("avc1", "H264 - MPEG-4 AVC"))
        assertEquals("23.976 fps (Live 24.0)", VideoStatsFormatter.formatFps(24000.0 / 1001.0, 24.0))
        assertEquals("24 fps", VideoStatsFormatter.formatFps(24.0, 0.0))
        assertEquals(10, VideoStatsFormatter.detectBitDepthFromPixelFormat("yuv420p10le"))
        assertEquals(10, VideoStatsFormatter.detectBitDepthFromPixelFormat("p010"))
        assertEquals(8, VideoStatsFormatter.detectBitDepthFromPixelFormat("nv12"))
        val mpvHdr = VideoStatsFormatter.buildMpvHdrInfo("bt.2020", "pq", "bt.2020-ncl", 4.0, toneMapped = true)
        assertEquals(HdrDetectionState.HDR, mpvHdr.state)
        assertEquals("HDR10", mpvHdr.format)
        assertTrue(mpvHdr.detailSummary(cinemaColorFilterActive = false).contains("GPU tone-mapped"))
        val mpvSdr = VideoStatsFormatter.buildMpvHdrInfo("bt.709", "bt.1886", "bt.709", 1.0, toneMapped = false)
        assertEquals(HdrDetectionState.SDR, mpvSdr.state)
    }

    private fun buildSyntheticMkv(
        codecId: String,
        videoChildren: ByteArray = ByteArray(0),
        trackChildren: ByteArray = ByteArray(0),
        hevcBitDepth: Int = 0
    ): ByteArray {
        val ebmlHeader = ebmlElement(0x1A45DFA3L, byteArrayOf(0x42, 0x86.toByte(), 0x81.toByte(), 0x01))
        val codecPrivate = if (hevcBitDepth >= 8) {
            val cfg = ByteArray(23).apply {
                this[17] = (hevcBitDepth - 8).toByte()
            }
            ebmlElement(0x63A2L, cfg)
        } else {
            ByteArray(0)
        }
        val videoEl = if (videoChildren.isNotEmpty()) ebmlElement(0xE0L, videoChildren) else ByteArray(0)
        val trackEntry = ebmlElement(
            0xAEL,
            codecPrivate + // Intentionally before CodecID to verify order-independent parsing
                ebmlElement(0x83L, byteArrayOf(1)) + // Video track
                ebmlElement(0x86L, codecId.toByteArray(Charsets.US_ASCII)) +
                videoEl +
                trackChildren
        )
        val tracks = ebmlElement(0x1654AE6BL, trackEntry)
        val seg = ebmlElement(0x18538067L, tracks)
        return ebmlHeader + seg
    }

    private fun ebmlElement(id: Long, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var shift = 56
        var started = false
        while (shift >= 0) {
            val b = ((id ushr shift) and 0xFFL).toInt()
            if (b != 0 || started || shift == 0) {
                started = true
                out.write(b)
            }
            shift -= 8
        }
        val size = payload.size
        when {
            size < 0x7F -> out.write(0x80 or size)
            size < 0x3FFF -> {
                out.write(0x40 or (size ushr 8))
                out.write(size and 0xFF)
            }
            else -> error("Synthetic element too large: $size")
        }
        out.write(payload)
        return out.toByteArray()
    }

    private fun mp4Box(type: String, payload: ByteArray): ByteArray {
        val total = 8 + payload.size
        val out = ByteArray(total)
        out[0] = ((total ushr 24) and 0xFF).toByte()
        out[1] = ((total ushr 16) and 0xFF).toByte()
        out[2] = ((total ushr 8) and 0xFF).toByte()
        out[3] = (total and 0xFF).toByte()
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        System.arraycopy(typeBytes, 0, out, 4, 4)
        System.arraycopy(payload, 0, out, 8, payload.size)
        return out
    }
}
