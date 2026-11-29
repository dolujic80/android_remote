package com.androidremote.host

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

object ShellOutput {
    /**
     * Reads a shell command's whole output. libadb-android throws "Stream closed" instead of
     * returning -1 when the device closes the stream while we are waiting for more, which is
     * exactly what happens for commands that print nothing (like `appops set`). If the stream
     * really is closed, that just means the output has ended.
     */
    fun readAll(input: InputStream, isClosed: () -> Boolean): String =
        readAllBytes(input, isClosed).toString(Charsets.UTF_8).trim()

    /** Same, for binary output such as a PNG from `exec:screencap -p`. */
    fun readAllBytes(input: InputStream, isClosed: () -> Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        try {
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
            }
        } catch (e: IOException) {
            if (!isClosed()) throw e
        }
        return out.toByteArray()
    }
}
