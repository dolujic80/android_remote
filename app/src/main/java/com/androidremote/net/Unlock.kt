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

    /** Patterns are cell numbers 1..9, left to right and top to bottom, e.g. "14789". */
    fun isValid(kind: Int, secret: String): Boolean = when (kind) {
        KIND_PATTERN -> secret.length in 4..9 && secret.all { it in '1'..'9' } && secret.toSet().size == secret.length
        KIND_PIN -> secret.length in 4..16 && secret.all { it in '0'..'9' }
        else -> false
    }

    fun encode(kind: Int, secret: String): ByteArray {
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).use {
            it.writeByte(kind)
            it.writeUTF(secret)
        }
        return bos.toByteArray()
    }

    fun decode(input: DataInputStream): Pair<Int, String> = input.readUnsignedByte() to input.readUTF()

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
