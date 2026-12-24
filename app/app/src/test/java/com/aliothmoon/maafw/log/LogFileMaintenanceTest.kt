package com.aliothmoon.maafw.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LogFileMaintenanceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `missing file returns unchanged`() {
        val missing = File(tempFolder.root, "gui.out")
        val res = LogFileMaintenance.maintainGuiOut(missing, nowMs = 100_000L, autoCleanLogs = true)
        assertEquals(GuiOutMaintenanceResult.UNCHANGED, res)
    }

    @Test
    fun `fresh small file remains unchanged`() {
        val file = tempFolder.newFile("gui.out")
        val content = "INFO start\nINFO ready\n"
        file.writeText(content, Charsets.UTF_8)
        val now = file.lastModified() + 60_000L

        val res = LogFileMaintenance.maintainGuiOut(file, nowMs = now, autoCleanLogs = true)
        assertEquals(GuiOutMaintenanceResult.UNCHANGED, res)
        assertEquals(content, file.readText(Charsets.UTF_8))
    }

    @Test
    fun `stale file is deleted when autoCleanLogs enabled`() {
        val file = tempFolder.newFile("gui.out")
        file.writeText("old diagnostic output\n", Charsets.UTF_8)
        val now = file.lastModified() + LogFileMaintenance.DEFAULT_GUI_OUT_STALE_MS

        val res = LogFileMaintenance.maintainGuiOut(file, nowMs = now, autoCleanLogs = true)
        assertEquals(GuiOutMaintenanceResult.DELETED_STALE, res)
        assertFalse(file.exists())
    }

    @Test
    fun `stale oversized file is truncated instead of deleted when autoCleanLogs disabled`() {
        val file = tempFolder.newFile("gui.out")
        val line = "2026-12-25 日志行测试内容 abcdefghijklmnopqrstuvwxyz0123456789\n"
        val sb = StringBuilder()
        while (sb.length < 2_500_000) sb.append(line)
        file.writeText(sb.toString(), Charsets.UTF_8)
        val now = file.lastModified() + LogFileMaintenance.DEFAULT_GUI_OUT_STALE_MS + 1_000L
        val marker = "[host] TRUNCATED marker\n"

        val res = LogFileMaintenance.maintainGuiOut(
            file = file,
            nowMs = now,
            autoCleanLogs = false,
            markerLine = marker,
        )
        assertEquals(GuiOutMaintenanceResult.TRUNCATED_SIZE, res)
        assertTrue(file.exists())
        val text = file.readText(Charsets.UTF_8)
        assertTrue(text.startsWith(marker))
        assertTrue(file.length() <= LogFileMaintenance.DEFAULT_GUI_OUT_KEEP_BYTES + marker.toByteArray(Charsets.UTF_8).size)
        // Must align to full UTF-8 line boundary without replacement char U+FFFD
        assertFalse(text.contains('\uFFFD'))
        val lines = text.lines()
        assertEquals(line.trimEnd('\n'), lines[1])
    }

    @Test
    fun `fresh oversized file is truncated to tail`() {
        val file = tempFolder.newFile("gui.out")
        val chunk = "INFO line payload 0123456789 中文测试\n"
        val bytes = buildString {
            var i = 0
            while (length < 2_200_000) {
                append(i++)
                append(' ')
                append(chunk)
            }
        }
        file.writeText(bytes, Charsets.UTF_8)
        val now = file.lastModified() + 10_000L
        val marker = "[host] TRUNCATED fresh\n"

        val res = LogFileMaintenance.maintainGuiOut(
            file = file,
            nowMs = now,
            autoCleanLogs = true,
            markerLine = marker,
        )
        assertEquals(GuiOutMaintenanceResult.TRUNCATED_SIZE, res)
        val resultText = file.readText(Charsets.UTF_8)
        assertTrue(resultText.startsWith(marker))
        assertFalse(resultText.contains('\uFFFD'))
        assertTrue(resultText.endsWith(chunk))
        assertTrue(file.length() <= LogFileMaintenance.DEFAULT_GUI_OUT_KEEP_BYTES + marker.toByteArray(Charsets.UTF_8).size)
    }
}
