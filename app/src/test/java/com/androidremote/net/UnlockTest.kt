package com.androidremote.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream

class UnlockTest {
    @Test
    fun roundTrip() {
        val (kind, secret) = Unlock.decode(DataInputStream(ByteArrayInputStream(Unlock.encode(Unlock.KIND_PATTERN, "14789"))))
        assertEquals(Unlock.KIND_PATTERN, kind)
        assertEquals("14789", secret)
    }

    @Test
    fun validation() {
        assertTrue(Unlock.isValid(Unlock.KIND_PATTERN, "1478"))
        assertFalse(Unlock.isValid(Unlock.KIND_PATTERN, "147"))      // too short
        assertFalse(Unlock.isValid(Unlock.KIND_PATTERN, "1471"))     // repeated dot
        assertFalse(Unlock.isValid(Unlock.KIND_PATTERN, "1408"))     // no cell 0
        assertTrue(Unlock.isValid(Unlock.KIND_PIN, "0420"))
        assertFalse(Unlock.isValid(Unlock.KIND_PIN, "042"))
        assertFalse(Unlock.isValid(Unlock.KIND_PIN, "04a0"))
        assertFalse(Unlock.isValid(99, "1234"))
    }

    @Test
    fun cellsPassedThroughByAStraightLine() {
        assertEquals(2, Unlock.skippedBetween(1, 3))
        assertEquals(4, Unlock.skippedBetween(1, 7))
        assertEquals(5, Unlock.skippedBetween(1, 9))
        assertEquals(5, Unlock.skippedBetween(3, 7))
        assertEquals(5, Unlock.skippedBetween(2, 8))
        assertEquals(5, Unlock.skippedBetween(4, 6))
        assertNull(Unlock.skippedBetween(1, 2))
        assertNull(Unlock.skippedBetween(1, 6))   // knight move: passes between cells
        assertNull(Unlock.skippedBetween(5, 5))
    }

    @Test
    fun patternPointsAreCellCentresOfTheBox() {
        val p = Unlock.patternPoints(100f, 200f, 300f, 300f, "159")
        assertEquals(Pair(150f, 250f), p[0])
        assertEquals(Pair(250f, 350f), p[1])
        assertEquals(Pair(350f, 450f), p[2])
    }
}
