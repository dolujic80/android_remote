package com.androidremote.usbadb

import java.io.Closeable
import java.io.IOException

/** A byte pipe to an adbd: a USB bulk endpoint pair on the phone, or an in-memory queue in tests. */
interface AdbTransport : Closeable {
    @Throws(IOException::class)
    fun write(data: ByteArray, length: Int)

    /** Fills [buffer] with exactly [length] bytes, or throws SocketTimeoutException after [timeoutMs]. */
    @Throws(IOException::class)
    fun readFully(buffer: ByteArray, length: Int, timeoutMs: Int)
}
