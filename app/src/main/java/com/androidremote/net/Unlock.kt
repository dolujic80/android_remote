package com.androidremote.net

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * Unlocking a PIN/pattern-locked phone. Android hides the unlock screen from screen sharing, so it
 * can't be operated by sight: the controller sends the secret (inside the encrypted channel, never
 * stored on the host) and the host enters it blind through its accessibility service.
 */
object Unlock {
    const val KIND_PATTERN = 1
    const val KIND_PIN = 2
    /** Draws a short (3-dot) line to check where the dots are. Never counts as a wrong attempt. */
    const val KIND_TEST = 3

    /** Where the pattern grid is when the phone doesn't tell us: left edge, top edge, side (fractions of width/height/width). */
    fun defaultGeometry() = floatArrayOf(0.125f, 0.46f, 0.75f)

    class Request(val kind: Int, val secret: String, val geometry: FloatArray)

    /** Patterns are cell numbers 1..9, left to right and top to bottom, e.g. "14789". */
    fun isValid(kind: Int, secret: String): Boolean = when (kind) {
        KIND_PATTERN -> validCells(secret, 4..9)
        KIND_TEST -> validCells(secret, 3..3)
        KIND_PIN -> secret.length in 4..16 && secret.all { it in '0'..'9' }
        else -> false
    }

    private fun validCells(secret: String, length: IntRange) =
        secret.length in length && secret.all { it in '1'..'9' } && secret.toSet().size == secret.length

    fun encode(kind: Int, secret: String, geometry: FloatArray = defaultGeometry()): ByteArray {
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).use {
            it.writeByte(kind)
            it.writeUTF(secret)
            geometry.take(3).forEach { v -> it.writeFloat(v) }
        }
        return bos.toByteArray()
    }

    fun decode(input: DataInputStream): Request {
        val kind = input.readUnsignedByte()
        val secret = input.readUTF()
        val g = defaultGeometry()
        try {
            for (i in 0..2) g[i] = input.readFloat()
        } catch (_: java.io.EOFException) {
            // An older controller sent no geometry: use the defaults.
        }
        // Whatever arrives, keep the grid on the screen.
        g[0] = g[0].coerceIn(0f, 0.5f)
        g[1] = g[1].coerceIn(0.1f, 0.9f)
        g[2] = g[2].coerceIn(0.3f, 1f)
        return Request(kind, secret, g)
    }

    /** The cell a straight line from [a] to [b] passes through, which Android adds to the pattern by itself. */
    fun skippedBetween(a: Int, b: Int): Int? {
        val ra = (a - 1) / 3; val ca = (a - 1) % 3
        val rb = (b - 1) / 3; val cb = (b - 1) % 3
        if (a == b || (ra + rb) % 2 != 0 || (ca + cb) % 2 != 0) return null
        return (ra + rb) / 2 * 3 + (ca + cb) / 2 + 1
    }

    /** Centres of the pattern's cells (equal thirds of the given box), in the order they are drawn. */
    fun patternPoints(left: Float, top: Float, width: Float, height: Float, secret: String): List<Pair<Float, Float>> =
        secret.map { ch ->
            val cell = ch - '1'
            Pair(left + (cell % 3 + 0.5f) / 3f * width, top + (cell / 3 + 0.5f) / 3f * height)
        }
}
