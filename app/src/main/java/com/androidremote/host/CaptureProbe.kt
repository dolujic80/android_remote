package com.androidremote.host

/** Judging whether a screenshot taken as the ADB shell user shows anything, or is blacked out. */
object CaptureProbe {
    /** Share of pixels (ARGB ints) that are not near-black. Alpha is ignored. */
    fun nonBlackFraction(pixels: IntArray, threshold: Int = 24): Double {
        if (pixels.isEmpty()) return 0.0
        var lit = 0
        for (p in pixels) {
            val r = (p shr 16) and 0xff
            val g = (p shr 8) and 0xff
            val b = p and 0xff
            if (maxOf(r, g, b) > threshold) lit++
        }
        return lit.toDouble() / pixels.size
    }

    fun isBlackedOut(fraction: Double) = fraction < 0.0005
}
