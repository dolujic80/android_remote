package com.androidremote.usbadb

import com.androidremote.host.AdbInstall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbInstallTest {
    @Test
    fun readsInstalledVersionFromDumpsys() {
        val dump = "Packages:\n  Package [com.androidremote] (abc):\n    versionCode=2 minSdk=26 targetSdk=35\n    versionName=1.1"
        assertEquals(2L, AdbInstall.installedVersion("com.androidremote") { dump })
    }

    @Test
    fun missingPackageGivesNull() {
        assertNull(AdbInstall.installedVersion("com.androidremote") { "Unable to find package: com.androidremote" })
        assertNull(AdbInstall.installedVersion("com.androidremote") { "" })
    }

    @Test
    fun successIsRecognisedOnlyForTheSuccessLine() {
        assertTrue(AdbInstall.succeeded("Success"))
        assertTrue(AdbInstall.succeeded("Performing Streamed Install\nSuccess\n"))
        assertFalse(AdbInstall.succeeded("Failure [INSTALL_FAILED_OLDER_SDK]"))
        assertFalse(AdbInstall.succeeded(""))
    }

    @Test
    fun commonFailuresGetPlainExplanations() {
        assertTrue(AdbInstall.explain("Failure [INSTALL_FAILED_USER_RESTRICTED: Install canceled by user]").contains("Install via USB"))
        assertTrue(AdbInstall.explain("Failure [INSTALL_FAILED_OLDER_SDK]").contains("too old"))
        assertTrue(AdbInstall.explain("Failure [INSTALL_FAILED_VERSION_DOWNGRADE]").contains("newer version"))
        assertEquals("Failure [INSTALL_FAILED_SOMETHING_NEW]", AdbInstall.explain("Failure [INSTALL_FAILED_SOMETHING_NEW]"))
    }
}
