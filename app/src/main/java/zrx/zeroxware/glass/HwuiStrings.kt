package zrx.zeroxware.glass

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The strings libhwui keeps in this process's memory: its shaders are global `std::string`s, found
 * by their pointers in the library's data segment.
 */
internal object HwuiStrings {
    /** A string in memory. */
    class Text(val address: Long, val bytes: ByteArray) {
        /** One char a byte: vivo's comments are not ASCII. */
        val source = String(bytes, Charsets.ISO_8859_1)

        /** Writes [fresh], as long as the string itself, over it; whether it reads back the same. */
        fun overwrite(fresh: ByteArray): Boolean {
            require(fresh.size == bytes.size) { "${fresh.size} bytes over ${bytes.size}" }
            Memory.write(address, fresh)
            return Memory.read(address, fresh.size).contentEquals(fresh)
        }
    }

    /** libhwui's global strings of at least [minLength] bytes that contain the text [containing]. */
    fun find(minLength: Int, containing: String): List<Text> {
        val data = ArrayList<LongRange>()
        val maps = Maps(File("/proc/self/maps").readText(Charsets.ISO_8859_1))
        // .bss follows the library's own data as an anonymous mapping.
        maps.library("/libhwui.so\n", data)
        val texts = ArrayList<Text>()
        data.forEach { range ->
            val size = (range.last + 1 - range.first).toInt()
            if (size > MAX_DATA) return@forEach
            val words = ByteBuffer.wrap(Memory.read(range.first, size)).order(ByteOrder.nativeOrder()).asLongBuffer()
            for (i in 0 until words.limit() - 2) {
                // libc++'s long string: capacity with bit 0 set, size, pointer.
                val capacity = words[i]
                val length = words[i + 1]
                val pointer = words[i + 2]
                if (capacity and 1L == 0L || length < minLength || length > MAX_TEXT || capacity - 1 < length || capacity > 2 * MAX_TEXT) continue
                val address = pointer and TAG_MASK
                if (!maps.writable(address, address + length)) continue
                val text = Text(pointer, Memory.read(pointer, length.toInt()))
                if (containing in text.source) texts += text
            }
        }
        return texts
    }

    /** `/proc/self/maps`; thousands of lines, so a line is only taken apart when it is asked for. */
    private class Maps(private val text: String) {
        private var at = 0

        private fun hex(): Long {
            var value = 0L
            while (at < text.length) {
                val c = text[at++]
                val digit = if (c in '0'..'9') c - '0' else if (c in 'a'..'f') c - 'a' + 10 else break
                value = value shl 4 or digit.toLong()
            }
            return value
        }

        /** The writable mappings of the file whose lines end with [suffix], and the .bss right after. */
        fun library(suffix: String, into: MutableList<LongRange>) {
            var hit = text.indexOf(suffix)
            var end = -1L
            while (hit >= 0) {
                at = text.lastIndexOf('\n', hit) + 1
                val from = hex()
                val to = hex()
                if (text.startsWith("rw-p", at)) into += from until to
                end = to
                at = hit + suffix.length
                hit = text.indexOf(suffix, at)
            }
            if (end < 0) return
            // `at` is at the line after the library's last one.
            val from = hex()
            val to = hex()
            if (from == end && text.startsWith("rw-p", at)) into += from until to
        }

        /** Whether [from] until [to] lies in one private writable mapping. */
        fun writable(from: Long, to: Long): Boolean {
            at = 0
            while (at < text.length) {
                val start = hex()
                if (start > from) return false
                val end = hex()
                if (from < end) return to <= end && text.startsWith("rw-p", at)
                at = text.indexOf('\n', at) + 1
                if (at == 0) return false
            }
            return false
        }
    }

    private const val MAX_DATA = 4 shl 20
    private const val MAX_TEXT = 1L shl 20
    /** Heap pointers carry a tag in their top byte. */
    private const val TAG_MASK = 0x00FFFFFFFFFFFFFFL

    /**
     * Reads and writes of this process's own memory through ART's Unsafe, a word at a time. Its bulk
     * copies (copyMemoryToPrimitiveArray) check their bounds with a native abort: not worth it here.
     */
    private object Memory {
        private val type = Class.forName("sun.misc.Unsafe")
        private val unsafe = type.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        private val getLong = type.getMethod("getLong", Long::class.java)
        private val putLong = type.getMethod("putLong", Long::class.java, Long::class.java)
        private val getByte = type.getMethod("getByte", Long::class.java)
        private val putByte = type.getMethod("putByte", Long::class.java, Byte::class.java)

        fun read(address: Long, size: Int): ByteArray {
            val buffer = ByteBuffer.allocate(size).order(ByteOrder.nativeOrder())
            var at = 0
            while (at + 8 <= size) {
                buffer.putLong(at, getLong.invoke(unsafe, address + at) as Long)
                at += 8
            }
            while (at < size) {
                buffer.put(at, getByte.invoke(unsafe, address + at) as Byte)
                at++
            }
            return buffer.array()
        }

        fun write(address: Long, bytes: ByteArray) {
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
            var at = 0
            while (at + 8 <= bytes.size) {
                putLong.invoke(unsafe, address + at, buffer.getLong(at))
                at += 8
            }
            while (at < bytes.size) {
                putByte.invoke(unsafe, address + at, bytes[at])
                at++
            }
        }
    }
}
