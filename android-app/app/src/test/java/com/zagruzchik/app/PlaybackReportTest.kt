package com.zagruzchik.app

import org.junit.Assert.*
import org.junit.Test

class PlaybackReportTest {
    @Test fun reportOmitsMessagesAndPathsButKeepsAppFrames() {
        val root = IllegalArgumentException("private URL")
        root.stackTrace = Array(10) { StackTraceElement("android.Media", "test", "secret", it) } +
            StackTraceElement("com.zagruzchik.app.Playback", "start", "secret", 42)
        val report = PlaybackReport.describe(RuntimeException("private title", root))
        assertFalse(report.contains("private"))
        assertFalse(report.contains("secret"))
        assertTrue(report.contains("IllegalArgumentException"))
        assertTrue(report.contains("Playback.start:42"))
    }

    @Test fun cyclicCausesAreBounded() {
        val a = Exception()
        a.initCause(Exception(a))
        assertEquals(5, PlaybackReport.describe(a).lines().count { it == "java.lang.Exception" })
    }
}
