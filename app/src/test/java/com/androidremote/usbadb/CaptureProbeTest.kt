package com.androidremote.usbadb

import com.androidremote.host.CaptureProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureProbeTest {
    @Test
    fun anAllBlackPictureIsBlockedOut() {
        val f = CaptureProbe.nonBlackFraction(IntArray(1000) { 0xFF000000.toInt() })
        assertEquals(0.0, f, 0.0)
        assertTrue(CaptureProbe.isBlackedOut(f))
    }

    @Test
    fun halfWhiteIsHalfLit() {
        val pixels = IntArray(1000) { if (it < 500) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }
        assertEquals(0.5, CaptureProbe.nonBlackFraction(pixels), 1e-9)
        assertFalse(CaptureProbe.isBlackedOut(0.5))
    }

    @Test
    fun alphaDoesNotCountAsContent() {
        // Fully opaque black vs transparent black are both just black.
        assertEquals(0.0, CaptureProbe.nonBlackFraction(intArrayOf(0x00000000, 0xFF000000.toInt())), 0.0)
    }

    @Test
    fun aDarkThemedScreenWithTextIsStillVisible() {
        val pixels = IntArray(10_000) { if (it % 20 == 0) 0xFFCCCCCC.toInt() else 0xFF101010.toInt() }
        assertFalse(CaptureProbe.isBlackedOut(CaptureProbe.nonBlackFraction(pixels)))
    }
}
