package com.androidremote

import org.junit.Assert.assertEquals
import org.junit.Test

class AppVersionTest {
    @Test fun showsNameAndBuild() = assertEquals("Version 1.13 (build 14)", AppVersion.format("1.13", 14))
    @Test fun missingNameIsMarked() = assertEquals("Version ? (build 0)", AppVersion.format(null, 0))
    @Test fun blankNameIsMarked() = assertEquals("Version ? (build 5)", AppVersion.format(" ", 5))
}
