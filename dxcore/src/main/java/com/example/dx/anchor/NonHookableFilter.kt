package com.example.dx.anchor

import java.lang.reflect.Executable
import java.lang.reflect.Modifier
import java.nio.ByteBuffer
import java.nio.ByteOrder

class NonHookableFilter(
    private val sortedUnsignedHashes: LongArray
) {

    data class Decision(
        val blocked: Boolean,
        val reason: String? = null
    )

    companion object {
        private val MAGIC = "DXNH".toByteArray(Charsets.US_ASCII)
        val EMPTY = NonHookableFilter(LongArray(0))

        fun fnv1a64(text: String): Long {
            var h = -0x340d631b7bdddcdbL
            val bytes = text.toByteArray(Charsets.UTF_8)
            for (b in bytes) {
                h = h xor (b.toLong() and 0xFFL)
                h *= 0x100000001B3L
            }
            return h
        }

        fun fromBinary(bytes: ByteArray): NonHookableFilter {
            if (bytes.size < 8) {
                throw IllegalStateException("Corrupted nonhookable.bin: size=${bytes.size}")
            }
            for (i in MAGIC.indices) {
                if (bytes[i] != MAGIC[i]) {
                    throw IllegalStateException("Invalid nonhookable.bin magic")
                }
            }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            buf.position(4)
            val count = buf.int
            val expectedSize = 8 + count * 8
            if (count < 0 || bytes.size != expectedSize) {
                throw IllegalStateException("Corrupted nonhookable.bin")
            }
            val arr = LongArray(count)
            for (i in 0 until count) {
                arr[i] = buf.long
            }
            return NonHookableFilter(arr)
        }

        fun fromClassNames(names: Collection<String>): NonHookableFilter {
            val hashes = names.map { fnv1a64(it) }.distinct().sortedWith { a, b ->
                java.lang.Long.compareUnsigned(a, b)
            }
            return NonHookableFilter(hashes.toLongArray())
        }
    }

    val size: Int
        get() = sortedUnsignedHashes.size

    fun isInNonHookableIndex(className: String): Boolean {
        if (sortedUnsignedHashes.isEmpty()) return false
        val target = fnv1a64(className)
        var lo = 0
        var hi = sortedUnsignedHashes.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val cmp = java.lang.Long.compareUnsigned(sortedUnsignedHashes[mid], target)
            when {
                cmp == 0 -> return true
                cmp < 0 -> lo = mid + 1
                else -> hi = mid - 1
            }
        }
        return false
    }

    fun checkClass(className: String, loadedClass: Class<*>? = null): Decision {
        if (isInNonHookableIndex(className)) {
            return Decision(blocked = true, reason = "nonhookable")
        }
        if (loadedClass != null) {
            if (loadedClass.isInterface) {
                return Decision(blocked = true, reason = "interface")
            }
            val concreteCount = try {
                loadedClass.declaredMethods.count { !Modifier.isAbstract(it.modifiers) } +
                    loadedClass.declaredConstructors.size
            } catch (_: Throwable) {
                -1
            }
            if (concreteCount == 0) {
                return Decision(blocked = true, reason = "no_concrete_methods")
            }
        }
        return Decision(blocked = false)
    }

    fun checkExecutable(executable: Executable): Decision {
        if (Modifier.isAbstract(executable.modifiers)) {
            return Decision(blocked = true, reason = "abstract")
        }
        return checkClass(executable.declaringClass.name, executable.declaringClass)
    }
}
