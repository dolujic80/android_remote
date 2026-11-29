package com.androidremote.usbadb

import com.androidremote.host.ShellOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

class ShellOutputTest {
    /** Behaves like libadb's stream: serves [data], then throws instead of returning -1. */
    private class ThrowingAtEnd(data: String, private val message: String = "Stream closed.") : InputStream() {
        private val inner = ByteArrayInputStream(data.toByteArray())
        override fun read(): Int = inner.read().also { if (it < 0) throw IOException(message) }
        override fun read(b: ByteArray, off: Int, len: Int): Int =
            inner.read(b, off, len).also { if (it < 0) throw IOException(message) }
    }

    @Test
    fun commandWithNoOutputIsAnEmptyResultNotAnError() {
        assertEquals("", ShellOutput.readAll(ThrowingAtEnd("")) { true })
    }

    @Test
    fun outputIsKeptWhenTheStreamClosesAfterIt() {
        assertEquals("Success", ShellOutput.readAll(ThrowingAtEnd("Success\n")) { true })
    }

    @Test
    fun aNormalEndOfStreamStillWorks() {
        assertEquals("a b", ShellOutput.readAll(ByteArrayInputStream("a b\n".toByteArray())) { false })
    }

    @Test
    fun aRealIoErrorOnAnOpenStreamIsNotHidden() {
        try {
            ShellOutput.readAll(ThrowingAtEnd("x", "Connection reset")) { false }
            fail("should have thrown")
        } catch (e: IOException) {
            assertEquals("Connection reset", e.message)
        }
    }
}
