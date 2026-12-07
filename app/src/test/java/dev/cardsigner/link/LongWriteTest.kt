package dev.cardsigner.link

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LongWriteTest {
    @Test fun partsInOrderMakeTheValue() {
        val w = LongWrite()
        assertTrue(w.add(0, byteArrayOf(1, 2)))
        assertTrue(w.add(2, byteArrayOf(3)))
        assertArrayEquals(byteArrayOf(1, 2, 3), w.finish())
        assertNull(w.finish())
    }

    @Test fun aGapDropsTheWrite() {
        val w = LongWrite()
        assertTrue(w.add(0, byteArrayOf(1, 2)))
        assertFalse(w.add(5, byteArrayOf(3)))
        assertNull(w.finish())
    }

    @Test fun moreThan512BytesIsRefused() {
        val w = LongWrite()
        assertTrue(w.add(0, ByteArray(500)))
        assertFalse(w.add(500, ByteArray(13)))
        assertNull(w.finish())
    }
}
