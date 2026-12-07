package dev.cardsigner.link

/**
 * The parts of one long (prepared) write, put together by offset. A browser cuts any value
 * longer than a packet into prepared writes, then executes them; Web Bluetooth gives the page no
 * say in this. At most [MAX] bytes, as for any attribute value.
 */
class LongWrite {
    private var buffer = ByteArray(0)

    /** Adds a part; false if it doesn't fit (a gap, or past the limit), and the write is dropped. */
    fun add(offset: Int, part: ByteArray): Boolean {
        if (offset != buffer.size || offset + part.size > MAX) {
            buffer = ByteArray(0)
            return false
        }
        buffer += part
        return true
    }

    /** The whole value, or null if nothing was collected; the buffer is empty again either way. */
    fun finish(): ByteArray? = buffer.takeIf { it.isNotEmpty() }.also { buffer = ByteArray(0) }

    companion object {
        const val MAX = 512
    }
}
