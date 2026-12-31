package com.example.dx.infra

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

internal object DxLzmaDecoder {

    private const val NUM_STATES = 12
    private const val NUM_POS_STATES_BITS_MAX = 4
    private const val NUM_POS_STATES_MAX = 1 shl NUM_POS_STATES_BITS_MAX
    private const val NUM_LEN_TO_POS_STATES = 4
    private const val NUM_ALIGN_BITS = 4
    private const val START_POS_MODEL_INDEX = 4
    private const val END_POS_MODEL_INDEX = 14
    private const val NUM_FULL_DISTANCES = 1 shl (END_POS_MODEL_INDEX ushr 1)
    private const val MATCH_MIN_LEN = 2

    private const val K_NUM_BIT_MODEL_TOTAL_BITS = 11
    private const val K_BIT_MODEL_TOTAL = 1 shl K_NUM_BIT_MODEL_TOTAL_BITS
    private const val K_NUM_MOVE_BITS = 5
    private const val K_TOP_MASK = (1 shl 24) - 1

    fun decompress(
        rawInput: InputStream,
        rawOutput: OutputStream,
        onProgress: ((written: Long, total: Long) -> Unit)? = null
    ): Long {
        val input = if (rawInput is BufferedInputStream) rawInput else BufferedInputStream(rawInput, 65536)
        val output = if (rawOutput is BufferedOutputStream) rawOutput else BufferedOutputStream(rawOutput, 65536)

        val header = ByteArray(13)
        var hdrRead = 0
        while (hdrRead < 13) {
            val n = input.read(header, hdrRead, 13 - hdrRead)
            if (n < 0) throw IOException("Truncated LZMA header")
            hdrRead += n
        }

        val props = header[0].toInt() and 0xFF
        if (props >= 9 * 5 * 5) throw IOException("Invalid LZMA properties byte: $props")
        val lc = props % 9
        val rem = props / 9
        val lp = rem % 5
        val pb = rem / 5

        var dictSize = (header[1].toInt() and 0xFF) or
            ((header[2].toInt() and 0xFF) shl 8) or
            ((header[3].toInt() and 0xFF) shl 16) or
            ((header[4].toInt() and 0xFF) shl 24)
        if (dictSize < 4096) dictSize = 4096
        if (dictSize > 64 * 1024 * 1024) throw IOException("Unsupported LZMA dictionary size: $dictSize")

        var outSize = 0L
        for (i in 0 until 8) {
            outSize = outSize or ((header[5 + i].toLong() and 0xFFL) shl (8 * i))
        }

        val written = DecoderInstance(lc, lp, pb, dictSize, input, output).decode(outSize, onProgress)
        output.flush()
        return written
    }

    private class OutWindow(private val windowSize: Int, private val out: OutputStream) {
        private val buf = ByteArray(windowSize)
        private var pos = 0
        private var streamPos = 0

        fun flush() {
            val size = pos - streamPos
            if (size > 0) {
                out.write(buf, streamPos, size)
                if (pos >= windowSize) pos = 0
                streamPos = pos
            }
        }

        fun copyBlock(distance: Int, len: Int) {
            var p = pos - distance - 1
            if (p < 0) p += windowSize
            var remaining = len
            while (remaining > 0) {
                if (p >= windowSize) p = 0
                buf[pos++] = buf[p++]
                if (pos >= windowSize) flush()
                remaining--
            }
        }

        fun putByte(b: Byte) {
            buf[pos++] = b
            if (pos >= windowSize) flush()
        }

        fun getByte(distance: Int): Byte {
            var p = pos - distance - 1
            if (p < 0) p += windowSize
            return buf[p]
        }
    }

    private class RangeDecoder(private val input: InputStream) {
        private var range = -1
        private var code = 0

        init {
            for (i in 0 until 5) {
                val b = input.read()
                if (b < 0) throw IOException("Truncated LZMA range coder init")
                code = (code shl 8) or b
            }
        }

        fun decodeDirectBits(numTotalBits: Int): Int {
            var result = 0
            for (i in numTotalBits downTo 1) {
                range = range ushr 1
                val t = (code - range) ushr 31
                code -= range and (t - 1)
                result = (result shl 1) or (1 - t)
                if ((range and K_TOP_MASK.inv()) == 0) {
                    val b = input.read()
                    if (b < 0) throw IOException("Unexpected EOF in LZMA direct bits")
                    code = (code shl 8) or b
                    range = range shl 8
                }
            }
            return result
        }

        fun decodeBit(probs: ShortArray, index: Int): Int {
            val prob = probs[index].toInt()
            val newBound = (range ushr K_NUM_BIT_MODEL_TOTAL_BITS) * prob
            return if ((code xor Int.MIN_VALUE) < (newBound xor Int.MIN_VALUE)) {
                range = newBound
                probs[index] = (prob + ((K_BIT_MODEL_TOTAL - prob) ushr K_NUM_MOVE_BITS)).toShort()
                if ((range and K_TOP_MASK.inv()) == 0) {
                    val b = input.read()
                    if (b < 0) throw IOException("Unexpected EOF in LZMA bit 0")
                    code = (code shl 8) or b
                    range = range shl 8
                }
                0
            } else {
                range -= newBound
                code -= newBound
                probs[index] = (prob - (prob ushr K_NUM_MOVE_BITS)).toShort()
                if ((range and K_TOP_MASK.inv()) == 0) {
                    val b = input.read()
                    if (b < 0) throw IOException("Unexpected EOF in LZMA bit 1")
                    code = (code shl 8) or b
                    range = range shl 8
                }
                1
            }
        }
    }

    private class BitTreeDecoder(private val numBitLevels: Int) {
        private val models = ShortArray(1 shl numBitLevels) { (K_BIT_MODEL_TOTAL ushr 1).toShort() }

        fun decode(rc: RangeDecoder): Int {
            var m = 1
            for (i in 0 until numBitLevels) {
                m = (m shl 1) + rc.decodeBit(models, m)
            }
            return m - (1 shl numBitLevels)
        }

        fun reverseDecode(rc: RangeDecoder): Int {
            var m = 1
            var symbol = 0
            for (bitIndex in 0 until numBitLevels) {
                val bit = rc.decodeBit(models, m)
                m = (m shl 1) + bit
                symbol = symbol or (bit shl bitIndex)
            }
            return symbol
        }
    }

    private class LenDecoder(numPosStates: Int) {
        private val choice = ShortArray(2) { (K_BIT_MODEL_TOTAL ushr 1).toShort() }
        private val lowCoder = Array(numPosStates) { BitTreeDecoder(3) }
        private val midCoder = Array(numPosStates) { BitTreeDecoder(3) }
        private val highCoder = BitTreeDecoder(8)

        fun decode(rc: RangeDecoder, posState: Int): Int {
            if (rc.decodeBit(choice, 0) == 0) {
                return lowCoder[posState].decode(rc)
            }
            var symbol = 8
            symbol += if (rc.decodeBit(choice, 1) == 0) {
                midCoder[posState].decode(rc)
            } else {
                8 + highCoder.decode(rc)
            }
            return symbol
        }
    }

    private class LiteralDecoder(private val numPrevBits: Int, numPosBits: Int) {
        private val posMask = (1 shl numPosBits) - 1
        private val coders = Array(1 shl (numPrevBits + numPosBits)) {
            ShortArray(0x300) { (K_BIT_MODEL_TOTAL ushr 1).toShort() }
        }

        private fun getSubCoder(pos: Int, prevByte: Byte): ShortArray {
            val idx = ((pos and posMask) shl numPrevBits) + ((prevByte.toInt() and 0xFF) ushr (8 - numPrevBits))
            return coders[idx]
        }

        fun decodeNormal(rc: RangeDecoder, pos: Int, prevByte: Byte): Byte {
            val dec = getSubCoder(pos, prevByte)
            var symbol = 1
            do {
                symbol = (symbol shl 1) or rc.decodeBit(dec, symbol)
            } while (symbol < 0x100)
            return symbol.toByte()
        }

        fun decodeWithMatchByte(rc: RangeDecoder, pos: Int, prevByte: Byte, matchByteInit: Byte): Byte {
            val dec = getSubCoder(pos, prevByte)
            var symbol = 1
            var matchByte = matchByteInit.toInt() and 0xFF
            do {
                val matchBit = (matchByte shr 7) and 1
                matchByte = matchByte shl 1
                val bit = rc.decodeBit(dec, ((1 + matchBit) shl 8) + symbol)
                symbol = (symbol shl 1) or bit
                if (matchBit != bit) {
                    while (symbol < 0x100) {
                        symbol = (symbol shl 1) or rc.decodeBit(dec, symbol)
                    }
                    break
                }
            } while (symbol < 0x100)
            return symbol.toByte()
        }
    }

    private class DecoderInstance(
        lc: Int,
        lp: Int,
        pb: Int,
        private val dictSize: Int,
        input: InputStream,
        output: OutputStream
    ) {
        private val outWindow = OutWindow(dictSize, output)
        private val rangeDecoder = RangeDecoder(input)
        private val numPosStates = 1 shl pb
        private val posStateMask = numPosStates - 1

        private val isMatchDecoders = ShortArray(NUM_STATES shl NUM_POS_STATES_BITS_MAX) { (K_BIT_MODEL_TOTAL ushr 1).toShort() }
        private val isRepDecoders = ShortArray(NUM_STATES) { (K_BIT_MODEL_TOTAL ushr 1).toShort() }
        private val isRepG0Decoders = ShortArray(NUM_STATES) { (K_BIT_MODEL_TOTAL ushr 1).toShort() }
        private val isRepG1Decoders = ShortArray(NUM_STATES) { (K_BIT_MODEL_TOTAL ushr 1).toShort() }
        private val isRepG2Decoders = ShortArray(NUM_STATES) { (K_BIT_MODEL_TOTAL ushr 1).toShort() }
        private val isRep0LongDecoders = ShortArray(NUM_STATES shl NUM_POS_STATES_BITS_MAX) { (K_BIT_MODEL_TOTAL ushr 1).toShort() }

        private val posSlotDecoder = Array(NUM_LEN_TO_POS_STATES) { BitTreeDecoder(6) }
        private val posDecoders = ShortArray(NUM_FULL_DISTANCES - END_POS_MODEL_INDEX) { (K_BIT_MODEL_TOTAL ushr 1).toShort() }
        private val posAlignDecoder = BitTreeDecoder(NUM_ALIGN_BITS)

        private val lenDecoder = LenDecoder(numPosStates)
        private val repLenDecoder = LenDecoder(numPosStates)
        private val literalDecoder = LiteralDecoder(lc, lp)

        private fun reverseDecode(models: ShortArray, startIndex: Int, numBitLevels: Int): Int {
            var m = 1
            var symbol = 0
            for (bitIndex in 0 until numBitLevels) {
                val bit = rangeDecoder.decodeBit(models, startIndex + m)
                m = (m shl 1) + bit
                symbol = symbol or (bit shl bitIndex)
            }
            return symbol
        }

        private fun stateUpdateChar(s: Int): Int = when {
            s < 4 -> 0
            s < 10 -> s - 3
            else -> s - 6
        }

        private fun stateUpdateMatch(s: Int): Int = if (s < 7) 7 else 10
        private fun stateUpdateRep(s: Int): Int = if (s < 7) 8 else 11
        private fun stateUpdateShortRep(s: Int): Int = if (s < 7) 9 else 11

        fun decode(outSize: Long, onProgress: ((Long, Long) -> Unit)?): Long {
            var state = 0
            var rep0 = 0
            var rep1 = 0
            var rep2 = 0
            var rep3 = 0
            var nowPos64 = 0L
            var prevByte: Byte = 0
            var nextProgressReport = 512L * 1024L

            while (outSize < 0L || nowPos64 < outSize) {
                val posState = (nowPos64.toInt()) and posStateMask
                if (rangeDecoder.decodeBit(isMatchDecoders, (state shl NUM_POS_STATES_BITS_MAX) + posState) == 0) {
                    prevByte = if (state >= 7) {
                        literalDecoder.decodeWithMatchByte(
                            rangeDecoder,
                            nowPos64.toInt(),
                            prevByte,
                            outWindow.getByte(rep0)
                        )
                    } else {
                        literalDecoder.decodeNormal(rangeDecoder, nowPos64.toInt(), prevByte)
                    }
                    outWindow.putByte(prevByte)
                    state = stateUpdateChar(state)
                    nowPos64++
                } else {
                    var len: Int
                    if (rangeDecoder.decodeBit(isRepDecoders, state) == 1) {
                        len = 0
                        if (rangeDecoder.decodeBit(isRepG0Decoders, state) == 0) {
                            if (rangeDecoder.decodeBit(isRep0LongDecoders, (state shl NUM_POS_STATES_BITS_MAX) + posState) == 0) {
                                state = stateUpdateShortRep(state)
                                len = 1
                            }
                        } else {
                            val distance: Int
                            if (rangeDecoder.decodeBit(isRepG1Decoders, state) == 0) {
                                distance = rep1
                            } else {
                                if (rangeDecoder.decodeBit(isRepG2Decoders, state) == 0) {
                                    distance = rep2
                                } else {
                                    distance = rep3
                                    rep3 = rep2
                                }
                                rep2 = rep1
                            }
                            rep1 = rep0
                            rep0 = distance
                        }
                        if (len == 0) {
                            len = repLenDecoder.decode(rangeDecoder, posState) + MATCH_MIN_LEN
                            state = stateUpdateRep(state)
                        }
                    } else {
                        rep3 = rep2
                        rep2 = rep1
                        rep1 = rep0
                        len = MATCH_MIN_LEN + lenDecoder.decode(rangeDecoder, posState)
                        state = stateUpdateMatch(state)
                        val lenToPosState = (len - MATCH_MIN_LEN).coerceAtMost(NUM_LEN_TO_POS_STATES - 1)
                        val posSlot = posSlotDecoder[lenToPosState].decode(rangeDecoder)
                        if (posSlot >= START_POS_MODEL_INDEX) {
                            val numDirectBits = (posSlot shr 1) - 1
                            rep0 = (2 or (posSlot and 1)) shl numDirectBits
                            if (posSlot < END_POS_MODEL_INDEX) {
                                rep0 += reverseDecode(posDecoders, rep0 - posSlot - 1, numDirectBits)
                            } else {
                                rep0 += rangeDecoder.decodeDirectBits(numDirectBits - NUM_ALIGN_BITS) shl NUM_ALIGN_BITS
                                rep0 += posAlignDecoder.reverseDecode(rangeDecoder)
                                if (rep0 < 0) {
                                    if (rep0 == -1) break
                                    throw IOException("Invalid LZMA negative distance")
                                }
                            }
                        } else {
                            rep0 = posSlot
                        }
                    }

                    if (rep0.toLong() >= nowPos64 || rep0 >= dictSize) {
                        throw IOException("Corrupt LZMA stream: rep0=$rep0, nowPos=$nowPos64")
                    }
                    outWindow.copyBlock(rep0, len)
                    nowPos64 += len
                    prevByte = outWindow.getByte(0)
                }

                if (onProgress != null && nowPos64 >= nextProgressReport) {
                    onProgress(nowPos64, outSize)
                    nextProgressReport = nowPos64 + 512L * 1024L
                }
            }
            outWindow.flush()
            onProgress?.invoke(nowPos64, outSize)
            return nowPos64
        }
    }
}
