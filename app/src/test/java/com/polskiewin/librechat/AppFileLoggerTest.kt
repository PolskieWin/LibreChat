package com.polskiewin.librechat

import com.polskiewin.librechat.util.AppFileLogger
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AppFileLoggerTest {
    @Test
    fun writesLogsAndCrashFileInsideAppDataAndRedactsSecrets() {
        val dir = Files.createTempDirectory("librechat_log_test").toFile()
        try {
            AppFileLogger.initWithDir(dir)
            AppFileLogger.e(
                "Auth",
                "Failed unlock passphrase=supersecret LCKEY1:AAAA1111BBBB2222 LC1:abcdefghijklmnopqrstuvwxyz"
            )
            AppFileLogger.logCrashSync("main", IllegalStateException("Test crash seed=deadbeef"))
            AppFileLogger.flushForTest()

            val appLog = File(dir, "app.log")
            val crashFile = File(dir, "crash_last.txt")
            assertTrue(appLog.exists())
            assertTrue(crashFile.exists())

            val logText = appLog.readText(Charsets.UTF_8)
            val crashText = crashFile.readText(Charsets.UTF_8)
            assertFalse(logText.contains("supersecret"))
            assertFalse(logText.contains("AAAA1111BBBB2222"))
            assertFalse(logText.contains("abcdefghijklmnopqrstuvwxyz"))
            assertTrue(logText.contains("LCKEY1:[REDACTED]"))
            assertTrue(logText.contains("LC1:[REDACTED_TICKET]"))
            assertFalse(crashText.contains("deadbeef"))
            assertTrue(crashText.contains("IllegalStateException"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
