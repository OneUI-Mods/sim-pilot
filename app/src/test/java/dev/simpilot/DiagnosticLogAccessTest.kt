package dev.simpilot

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticLogAccessTest {
    @Test
    fun tailStopsAfter160ValidEntriesAndSkipsIncompleteLines() {
        val file = File.createTempFile("diagnostics", ".jsonl")
        try {
            file.writeText((1..1000).joinToString("\n") + "\n不完全な行\n")
            var parsed = 0
            val entries =
                DiagnosticLogAccess.readRecent(file, 160) {
                    parsed++
                    it.toIntOrNull()
                }
            assertEquals((1000 downTo 841).toList(), entries)
            assertEquals(161, parsed)
        } finally {
            file.delete()
        }
    }

    @Test
    fun multibyteLinesAcrossBlocksAndMissingFinalNewlineArePreserved() {
        val file = File.createTempFile("diagnostics", ".jsonl")
        val line = "回線".repeat(4000)
        try {
            file.writeText("開始\r\n$line\n終了")
            assertEquals(listOf("終了", line, "開始"), DiagnosticLogAccess.readRecent(file, 160) { it })
        } finally {
            file.delete()
        }
    }

    @Test
    fun rotationRetriesExactlyOnce() {
        var attempts = 0
        val recovered = retryLogRead {
            if (++attempts == 1) throw FileNotFoundException()
            "読み込み成功"
        }
        assertEquals("読み込み成功", recovered.getOrThrow())
        assertEquals(2, attempts)
        val failed = retryLogRead {
            attempts++
            throw IOException()
        }
        assertTrue(failed.isFailure)
        assertEquals(4, attempts)
    }
}
