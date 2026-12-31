package com.example.dx.infra

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Base64

class DxLzmaDecoderTest {

    companion object {

        private const val LZMA_UTF8_REPETITIVE_B64 =
            "XQAAAQD//////////wAiFgAEciBhv5d1QdsOxfs+SrfsErAJo8CauSl3IL4AFz92FDQro/GzikyRA32imyI/GXLDPvlRNkmuGj+4XVUdKJMdpQT0LbMQLhPxmLIoP/Sj//+R6AAA"

        private const val LZMA_BINARY_4KB_B64 =
            "XQAAAQD//////////wAACIs9zMaExMZxtQhIaMf8Frt8iFuWXoD2eAcB1KNNJSefzPZwLZdMU+VwjnRVl6HQQlSgrA1izgApREeqX4amrE0z4Ubm1MiITBNpH6mhlZECfbSomwbdNvIJ7Ij9xandCYytjhvUv/dU6NisJQh8+r7IWLewENrZbhVdlK0JdwtiZ7nDYMVtDbZRZMhEE6K43i1xFR8aK++hTyp5YpfA/mkF66Qyg/A31YDeO4wDocS7Mf/b8gTA"

        private const val LZMA_EMPTY_B64 =
            "XQAAAQD//////////wCD//v//8AAAAA="

        private const val LZMA_CUSTOM_PROPS_B64 =
            "OAAQAAD//////////wAgkISnk8ErYu/0LdKMyiobU9dH6JAVjbgIpv///MVAAA=="
    }

    private fun decodeLzma(compressed: ByteArray, onProgress: ((Long, Long) -> Unit)? = null): ByteArray {
        val out = ByteArrayOutputStream()
        val written = DxLzmaDecoder.decompress(ByteArrayInputStream(compressed), out, onProgress)
        val bytes = out.toByteArray()
        assertEquals(bytes.size.toLong(), written)
        return bytes
    }

    @Test
    fun noBundledFontBinariesRemainInAssets() {
        val fontsDir = File("../app/src/main/assets/fonts")
        val remaining = fontsDir.listFiles()?.filter { it.isFile } ?: emptyList()
        assertTrue(
            "Expected zero bundled font files in assets/fonts, found: ${remaining.map { it.name }}",
            remaining.isEmpty()
        )
        assertEquals("系统默认", DxFontManager.styleDisplayName(DxConfig.FONT_DEFAULT))
        assertEquals("MyFont", DxFontManager.styleDisplayName("${DxConfig.FONT_CUSTOM_PREFIX}MyFont.ttf"))
    }

    @Test
    fun decodesValidUtf8RepetitiveLzmaStreamWithEosMarker() {
        val expected = ("DX WeChat Module LZMA1 test payload! 点线UI测试数据 0123456789\n".repeat(12))
            .toByteArray(Charsets.UTF_8)
        val compressed = Base64.getDecoder().decode(LZMA_UTF8_REPETITIVE_B64)

        val progressCalls = ArrayList<Pair<Long, Long>>()
        val decoded = decodeLzma(compressed) { written, total ->
            progressCalls.add(written to total)
        }

        assertArrayEquals(expected, decoded)
        assertTrue("Expected final progress callback", progressCalls.isNotEmpty())
        assertEquals(expected.size.toLong(), progressCalls.last().first)
    }

    @Test
    fun decodesValidBinary4KbStreamWithUnknownAndKnownSizes() {
        val block = ByteArray(256) { i -> ((i * 31 + (i / 17) * 7) and 0xFF).toByte() }
        val expected = ByteArray(4096) { idx -> block[idx % 256] }
        val compressedEos = Base64.getDecoder().decode(LZMA_BINARY_4KB_B64)

        assertArrayEquals(expected, decodeLzma(compressedEos))

        val compressedKnownSize = compressedEos.copyOf()
        val len = expected.size.toLong()
        for (i in 0 until 8) {
            compressedKnownSize[5 + i] = ((len ushr (8 * i)) and 0xFFL).toByte()
        }
        assertArrayEquals(expected, decodeLzma(compressedKnownSize))
    }

    @Test
    fun decodesEmptyAndCustomPropsLzmaStreams() {

        val emptyCompressed = Base64.getDecoder().decode(LZMA_EMPTY_B64)
        assertEquals(0, decodeLzma(emptyCompressed).size)

        val expectedCustom = "ABCD1234abcd5678".repeat(40).toByteArray(Charsets.US_ASCII)
        val customCompressed = Base64.getDecoder().decode(LZMA_CUSTOM_PROPS_B64)
        assertArrayEquals(expectedCustom, decodeLzma(customCompressed))
    }

    @Test
    fun rejectsTruncatedHeadersInvalidPropertiesAndOversizedDictionaries() {

        assertThrowsIoException("Truncated header") {
            DxLzmaDecoder.decompress(ByteArrayInputStream(byteArrayOf(0x5D, 0x00, 0x00)), ByteArrayOutputStream())
        }

        val badProps = ByteArray(20)
        badProps[0] = 225.toByte()
        assertThrowsIoException("Invalid properties byte") {
            DxLzmaDecoder.decompress(ByteArrayInputStream(badProps), ByteArrayOutputStream())
        }

        val hugeDict = ByteArray(20)
        hugeDict[0] = 0x5D
        val dict128Mb = 128 * 1024 * 1024
        hugeDict[1] = (dict128Mb and 0xFF).toByte()
        hugeDict[2] = ((dict128Mb ushr 8) and 0xFF).toByte()
        hugeDict[3] = ((dict128Mb ushr 16) and 0xFF).toByte()
        hugeDict[4] = ((dict128Mb ushr 24) and 0xFF).toByte()
        assertThrowsIoException("Oversized dictionary") {
            DxLzmaDecoder.decompress(ByteArrayInputStream(hugeDict), ByteArrayOutputStream())
        }

        val shortRangeInit = ByteArray(16)
        shortRangeInit[0] = 0x5D
        shortRangeInit[2] = 0x10
        assertThrowsIoException("Truncated range coder init") {
            DxLzmaDecoder.decompress(ByteArrayInputStream(shortRangeInit), ByteArrayOutputStream())
        }

        val valid = Base64.getDecoder().decode(LZMA_BINARY_4KB_B64)
        val truncatedPayload = valid.copyOf(32)
        assertThrowsIoException("Truncated mid-stream") {
            DxLzmaDecoder.decompress(ByteArrayInputStream(truncatedPayload), ByteArrayOutputStream())
        }
    }

    private fun assertThrowsIoException(label: String, block: () -> Unit) {
        try {
            block()
            fail("Expected IOException for: $label")
        } catch (_: IOException) {

        }
    }
}
